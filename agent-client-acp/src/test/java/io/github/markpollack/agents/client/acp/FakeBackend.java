/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.client.DefaultAgentOptions;
import io.github.markpollack.agents.model.AgentGeneration;
import io.github.markpollack.agents.model.AgentGenerationMetadata;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.model.AgentResponse;
import io.github.markpollack.agents.model.AgentResponseMetadata;
import io.github.markpollack.agents.model.AgentTaskRequest;

/**
 * A backend whose provider answers without a CLI: each turn streams two text events, asks
 * permission to write when the session asks before acting, and answers with the turn
 * number of its session, so a kept session shows up as a rising count.
 */
final class FakeBackend implements AcpBackend {

	final AtomicInteger sessions = new AtomicInteger();

	volatile String lastInstructions;

	/** Set to make the next turn wait until it is stopped. */
	volatile CountDownLatch hang;

	/** How long a stopped turn takes to end, as a real CLI does after an interrupt. */
	volatile Duration stopLag = Duration.ZERO;

	/** The caller of the last turn that asked, as the asker reported it. */
	volatile Optional<AcpCaller> lastTurnCaller = Optional.empty();

	/** Who answered the last permission request. */
	volatile Optional<AcpCaller> lastAnsweredBy = Optional.empty();

	/**
	 * When set, called where the adapter's handlers run, with the phase (session setup or
	 * a turn) and the session's directory.
	 */
	volatile java.util.function.BiConsumer<String, Path> probe;

	@Override
	public String name() {
		return "claude";
	}

	@Override
	public Optional<String> refusal(AcpSessionOptions options) {
		return Boolean.TRUE.equals(options.operatorSettings()) ? Optional.of("fake keeps operator settings out")
				: Optional.empty();
	}

	@Override
	public AgentExecutionProvider provider(Path directory, AcpSessionOptions options, AcpPermissionAsker asker) {
		this.sessions.incrementAndGet();
		var probing = this.probe;
		if (probing != null)
			probing.accept("session", directory);
		boolean ask = Boolean.TRUE.equals(options.askBeforeActing());
		return new AgentExecutionProvider() {
			@Override
			public Connection open(AgentOptions agentOptions) {
				lastInstructions = agentOptions.getSystemInstructions();
				var turns = new AtomicInteger();
				return new Connection() {
					@Override
					public Turn prepare(String executionId) {
						return prepare(executionId, event -> {
						});
					}

					@Override
					public Turn prepare(String executionId, java.util.function.Consumer<Map<String, Object>> progress) {
						int turn = turns.incrementAndGet();
						var stopped = new CountDownLatch(1);
						return new Turn() {
							@Override
							public AgentResponse call(AgentTaskRequest request) {
								var probing = probe;
								if (probing != null)
									probing.accept("turn", directory);
								var waitFor = hang;
								if (waitFor != null) {
									waitFor.countDown();
									await(stopped);
									throw new java.util.concurrent.CancellationException("stopped");
								}
								progress.accept(Map.of("text", "turn " + turn + ": "));
								progress.accept(Map.of("toolNames", List.of("Write")));
								String verdict = ask ? verdict(asker) : "acted";
								progress.accept(Map.of("text", verdict + " " + request.goal()));
								return response("turn " + turn + ": " + verdict + " " + request.goal());
							}

							@Override
							public void stop(boolean mayInterruptIfRunning) {
								lag(stopLag);
								stopped.countDown();
							}
						};
					}

					@Override
					public void close() {
					}
				};
			}
		};
	}

	/** When set, a turn asks through this instead of a plain Write request. */
	volatile java.util.function.Predicate<AcpPermissionAsker> asking;

	private String verdict(AcpPermissionAsker asker) {
		var custom = this.asking;
		if (custom != null)
			return custom.test(asker) ? "allowed" : "denied";
		this.lastTurnCaller = asker.caller();
		var answer = asker.answer("Write", "Write notes.txt", AcpSchema.ToolKind.EDIT,
				Map.of("file_path", "notes.txt"));
		this.lastAnsweredBy = answer.answeredBy();
		return answer.allowed() ? "allowed" : "denied";
	}

	private static void lag(Duration lag) {
		try {
			Thread.sleep(lag.toMillis());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(30, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	private static AgentResponse response(String text) {
		return new AgentResponse(List.of(new AgentGeneration(text, new AgentGenerationMetadata("SUCCESS", Map.of()))),
				AgentResponseMetadata.builder().model("fake").duration(Duration.ZERO).build());
	}

	@Override
	public AgentOptions options(Path directory, AcpSessionOptions options) {
		return DefaultAgentOptions.builder()
			.workingDirectory(directory.toString())
			.systemInstructions(options.extraInstructions())
			.autoApprove(!Boolean.TRUE.equals(options.askBeforeActing()))
			.build();
	}

}
