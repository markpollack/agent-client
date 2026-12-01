/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.codex;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.client.ProviderReference;
import io.github.markpollack.agents.codexsdk.appserver.AppServerThreadSpec;
import io.github.markpollack.agents.codexsdk.appserver.CodexAppServer;
import io.github.markpollack.agents.model.AgentOptions;

/**
 * A Codex app-server session: one {@code codex app-server} process holding one thread. A
 * retained session runs its turns on that thread, one at a time, in the same process. If
 * the process dies, the next turn starts a new one and resumes the thread by id; nothing
 * is replayed. A one-shot connection runs one turn and closes.
 */
final class CodexAppServerConnection implements AgentExecutionProvider.Connection {

	private final CodexAppServerSettings settings;

	private final AgentOptions options;

	private final boolean retained;

	private final AppServerThreadSpec requested;

	private AppServerThreadSpec spec;

	private final List<CodexAppServer> generations = new ArrayList<>();

	private final List<String> diagnostics = new ArrayList<>();

	private CodexAppServer current;

	private String connectionId;

	private String threadId;

	private boolean dispatched;

	private boolean closed;

	CodexAppServerConnection(CodexAppServerSettings settings, AgentOptions options, boolean retained) {
		this.settings = settings;
		this.options = options;
		this.retained = retained;
		this.requested = settings.thread(options);
		this.spec = this.requested;
	}

	/** Start the process and the thread; a failure leaves nothing running. */
	synchronized void connect() {
		if (this.closed)
			throw new IllegalStateException("Connection is closed");
		var server = CodexAppServer.start(this.settings.executable(), this.spec.cwd(),
				this.settings.environment(this.options), this.settings.approvals());
		this.generations.add(server);
		this.current = server;
		this.connectionId = UUID.randomUUID().toString();
		try {
			if (!this.settings.operatorSettings())
				this.spec = this.requested.withoutOperatorSettings(server.operatorConfig(this.requested.cwd()),
						this.options.getEffort());
			this.threadId = this.threadId == null ? server.startThread(this.spec)
					: server.resumeThread(this.threadId, this.spec);
		}
		catch (RuntimeException ex) {
			server.close();
			throw ex;
		}
	}

	@Override
	public AgentExecutionProvider.Turn prepare(String executionId) {
		return prepare(executionId, event -> {
		});
	}

	@Override
	public synchronized AgentExecutionProvider.Turn prepare(String executionId,
			Consumer<Map<String, Object>> progress) {
		if (this.closed)
			throw new IllegalStateException("Connection is closed");
		if (this.dispatched && !this.retained)
			throw new IllegalStateException("One-shot connection cannot run a second turn");
		if (!this.current.isAlive()) {
			if (!this.retained)
				throw new IllegalStateException("Codex app server exited before the turn");
			this.diagnostics.add("codex app server reconnected: resumed thread " + this.threadId);
			connect();
		}
		this.dispatched = true;
		var server = this.current;
		return new CodexAppServerTurn(new CodexAppServerTurn.Target(server, this.threadId, this.connectionId),
				executionId, this.options, this.settings.timeout(this.options), progress,
				() -> diagnostic("codex app-server turn on " + this.threadId + " did not complete"));
	}

	private synchronized void diagnostic(String line) {
		this.diagnostics.add(line);
	}

	@Override
	public synchronized Optional<String> connectionId() {
		return Optional.ofNullable(this.connectionId);
	}

	@Override
	public synchronized Optional<ProviderReference> providerReference() {
		return Optional.ofNullable(this.threadId)
			.map(id -> new ProviderReference("codex", this.spec.cwd().toString(), id));
	}

	@Override
	public synchronized List<String> recordingDiagnostics() {
		return List.copyOf(this.diagnostics);
	}

	/** Close every process this session started and confirm each one has exited. */
	@Override
	public void close() {
		List<CodexAppServer> owned;
		synchronized (this) {
			this.closed = true;
			owned = List.copyOf(this.generations);
		}
		owned.forEach(CodexAppServer::close);
		var survivors = owned.stream().filter(server -> !server.terminated()).map(CodexAppServer::pid).toList();
		if (!survivors.isEmpty())
			throw new IllegalStateException("Codex app-server cessation is unconfirmed for pid " + survivors);
	}

}
