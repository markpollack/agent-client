/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.codex;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.codexsdk.appserver.AppServerEvent;
import io.github.markpollack.agents.codexsdk.appserver.AppServerTurnResult;
import io.github.markpollack.agents.codexsdk.appserver.CodexAppServer;
import io.github.markpollack.agents.model.AgentGeneration;
import io.github.markpollack.agents.model.AgentGenerationMetadata;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.model.AgentResponse;
import io.github.markpollack.agents.model.AgentResponseMetadata;
import io.github.markpollack.agents.model.AgentTaskRequest;

/**
 * One turn on an app-server thread. Items stream to the Client's progress lane as they
 * arrive. A stop interrupts the turn; if Codex does not end it within the grace, the
 * process is closed. Either way the turn returns only once its work has stopped.
 */
final class CodexAppServerTurn implements AgentExecutionProvider.Turn {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final Duration STOP_GRACE = Duration.ofSeconds(10);

	/** The exact process, thread and connection a turn runs on. */
	record Target(CodexAppServer server, String threadId, String connectionId) {
	}

	private final CodexAppServer server;

	private final String threadId;

	private final String connectionId;

	private final String executionId;

	private final AgentOptions options;

	private final Duration timeout;

	private final Consumer<Map<String, Object>> progress;

	private final Runnable unsafe;

	private boolean started;

	private boolean stopped;

	CodexAppServerTurn(Target target, String executionId, AgentOptions options, Duration timeout,
			Consumer<Map<String, Object>> progress, Runnable unsafe) {
		this.server = target.server();
		this.threadId = target.threadId();
		this.connectionId = target.connectionId();
		this.executionId = executionId;
		this.options = options;
		this.timeout = timeout;
		this.progress = progress;
		this.unsafe = unsafe;
	}

	@Override
	public AgentResponse call(AgentTaskRequest request) {
		begin();
		Instant start = Instant.now();
		try {
			AppServerTurnResult result = this.server.runTurn(this.threadId, request.goal(), this.options.getEffort(),
					this.options.getJsonSchema(), this::progress, this.timeout);
			if (!result.completed())
				this.unsafe.run();
			return response(result, Duration.between(start, Instant.now()));
		}
		catch (InterruptedException | TimeoutException | RuntimeException ex) {
			this.unsafe.run();
			throw failure(ex);
		}
	}

	private synchronized void begin() {
		if (this.stopped)
			throw new CancellationException("Turn stopped before dispatch");
		if (this.started)
			throw new IllegalStateException("Codex turn cannot replay");
		this.started = true;
	}

	private RuntimeException failure(Exception ex) {
		if (ex instanceof InterruptedException) {
			Thread.currentThread().interrupt();
			return new IllegalStateException("Codex app-server turn interrupted", ex);
		}
		if (ex instanceof TimeoutException)
			return new IllegalStateException("Codex app-server turn did not end within " + this.timeout, ex);
		return (RuntimeException) ex;
	}

	private void progress(AppServerEvent event) {
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("executionId", this.executionId);
		data.put("connectionId", this.connectionId);
		data.put("messageType", event.method());
		event.itemType().ifPresent(type -> data.put("itemType", type));
		var item = event.params().path("item");
		if ("agentMessage".equals(item.path("type").asText()) && "item/completed".equals(event.method()))
			data.put("text", item.path("text").asText(""));
		if ("commandExecution".equals(item.path("type").asText()) && item.path("command").isTextual())
			data.put("command", item.path("command").asText());
		this.progress.accept(data);
	}

	private AgentResponse response(AppServerTurnResult result, Duration duration) {
		String finish = result.completed() ? "SUCCESS" : "ERROR";
		String output = result.completed() ? result.finalText()
				: result.error().orElse("Codex turn " + result.status());
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("route", "app-server");
		fields.put("nativeReason", "turn/completed:" + result.status());
		fields.put("threadId", result.threadId());
		fields.put("turnId", result.turnId() == null ? "" : result.turnId());
		fields.put("approvals", result.approvals());
		fields.put("connectionId", this.connectionId);
		result.tokenUsage()
			.ifPresent(usage -> fields.put("tokenUsage",
					JSON.convertValue(usage, new TypeReference<Map<String, Object>>() {
					})));
		var generation = new AgentGeneration(output, new AgentGenerationMetadata(finish, Map.of()));
		var metadata = AgentResponseMetadata.builder()
			.model(this.options.getModel() == null ? "codex-default" : this.options.getModel())
			.duration(duration)
			.sessionId(result.threadId())
			.providerFields(Map.copyOf(fields))
			.build();
		return new AgentResponse(List.of(generation), metadata);
	}

	/**
	 * Interrupt the turn under either flag. If Codex has not ended it within the grace,
	 * close the process; the next turn of a retained session resumes the thread in a new
	 * one.
	 */
	@Override
	public void stop(boolean mayInterruptIfRunning) {
		boolean dispatched;
		synchronized (this) {
			this.stopped = true;
			dispatched = this.started;
		}
		if (!dispatched)
			return;
		this.server.interrupt(this.threadId);
		long deadline = System.nanoTime() + STOP_GRACE.toNanos();
		while (this.server.isAlive() && this.server.busy(this.threadId) && System.nanoTime() < deadline) {
			try {
				Thread.sleep(20);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		if (this.server.busy(this.threadId))
			this.server.close();
	}

}
