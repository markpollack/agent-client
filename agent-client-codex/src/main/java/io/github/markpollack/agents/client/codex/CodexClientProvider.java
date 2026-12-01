/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */
package io.github.markpollack.agents.client.codex;

import java.nio.file.Path;
import java.util.*;
import io.github.markpollack.agents.client.*;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalHandler;
import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;

/**
 * Codex on the Client lifecycle, by one of two routes.
 *
 * <p>
 * {@link CodexRoute#EXEC} (the default): one-shot runs one fresh {@code codex exec}
 * process; a retained session resumes the exact emitted thread with a replacement process
 * per turn.
 *
 * <p>
 * {@link CodexRoute#APP_SERVER}: one {@code codex app-server} process per session holds
 * its thread across turns, streams items to the Client's progress lane, and sends
 * approval requests to the configured {@link #builder() approvals} handler. Without a
 * handler, a session with auto-approve off is refused, and any request Codex still sends
 * is declined. The app server is marked experimental by Codex.
 */
public final class CodexClientProvider implements AgentExecutionProvider {

	private final CodexConfiguration configuration;

	private final CodexRoute route;

	private final CodexAppServerSettings appServer;

	private CodexClientProvider(Builder builder) {
		this.route = builder.route;
		this.appServer = new CodexAppServerSettings(builder.executable, builder.directory.toAbsolutePath().normalize(),
				builder.sandbox, builder.approvals, builder.askingPolicy, builder.untimed, builder.operatorSettings);
		this.configuration = new CodexConfiguration(builder.executable, builder.directory, builder.sessions,
				builder.capture, builder.version, builder.sandbox, builder.skipGitCheck, builder.captureObserver,
				builder.untimed);
	}

	public static Builder builder() {
		return new Builder();
	}

	@Override
	public Connection open(AgentOptions options) {
		return open(options, false);
	}

	@Override
	public Connection open(AgentOptions options, boolean retained) {
		if (this.route == CodexRoute.EXEC)
			return new CodexConnection(this.configuration, options, retained);
		var connection = new CodexAppServerConnection(this.appServer, options, retained);
		try {
			connection.connect();
			return connection;
		}
		catch (RuntimeException failure) {
			throw new ConnectionAcquisitionException("Codex app-server acquisition failed", failure, connection);
		}
	}

	/** The route this provider uses. */
	public CodexRoute route() {
		return this.route;
	}

	@Override
	public SessionCapabilities capabilities() {
		if (this.route == CodexRoute.APP_SERVER)
			return new SessionCapabilities(new Capability(true, Optional.empty()),
					new Capability(false, Optional.of("Cross-handle thread loading is not qualified")),
					new Capability(true, Optional.empty()));
		return new SessionCapabilities(new Capability(true, Optional.empty()),
				new Capability(false, Optional.of("Cross-handle thread loading is not qualified")),
				new Capability(false, Optional.of("Native progress is not implemented")));
	}

	public static final class Builder {

		private String executable = "codex";

		private Path directory = Path.of(".").toAbsolutePath().normalize();

		private Path sessions;

		private Path capture;

		private String version = "0.166.0";

		private SandboxMode sandbox = SandboxMode.READ_ONLY;

		private boolean skipGitCheck;

		private boolean untimed;

		private java.util.function.Consumer<CodexWitness> captureObserver;

		private CodexRoute route = CodexRoute.EXEC;

		private AppServerApprovalHandler approvals;

		private String askingPolicy = "untrusted";

		private boolean operatorSettings = true;

		/** Package-private test seam: observe each dispatched turn's capture handle. */
		Builder captureObserver(java.util.function.Consumer<CodexWitness> observer) {
			this.captureObserver = observer;
			return this;
		}

		public Builder codexPath(String executable) {
			this.executable = Objects.requireNonNull(executable);
			return this;
		}

		public Builder workingDirectory(Path directory) {
			this.directory = Objects.requireNonNull(directory);
			return this;
		}

		/**
		 * Exact native sessions tree to search by observed thread identity, never
		 * recency.
		 */
		public Builder nativeSessionsDirectory(Path directory) {
			this.sessions = Objects.requireNonNull(directory);
			return this;
		}

		/**
		 * Capture original bytes on the optional recording lane; version is checked
		 * against native metadata.
		 */
		public Builder acquisitionDirectory(Path directory, String version) {
			this.capture = Objects.requireNonNull(directory);
			this.version = Objects.requireNonNull(version);
			return this;
		}

		public Builder sandbox(SandboxMode sandbox) {
			this.sandbox = Objects.requireNonNull(sandbox);
			return this;
		}

		public Builder skipGitCheck(boolean skip) {
			this.skipGitCheck = skip;
			return this;
		}

		/**
		 * Wait for each Codex process without an execution deadline. Explicit Client
		 * deadlines still apply; for an untimed call also use
		 * {@code AgentClient.Builder.defaultTimeout(null)}, omit the request execution
		 * timeout, and wait with {@code AgentExecution.result()}. Cancellation and
		 * bounded cleanup are unchanged. Ordinary providers retain their configured
		 * timeout.
		 */
		public Builder withoutExecutionTimeout() {
			this.untimed = true;
			return this;
		}

		/**
		 * Reach Codex through {@code codex exec} (the default) or its app server.
		 */
		public Builder route(CodexRoute route) {
			this.route = Objects.requireNonNull(route);
			return this;
		}

		/**
		 * App-server route: answer Codex's approval requests, the counterpart of Claude's
		 * pre-tool-use hook. Applies to sessions whose options turn auto-approve off.
		 * @param handler called for each request on its own virtual thread; it may block
		 * while a person decides
		 * @param askOn {@code untrusted} (ask for everything not known safe) or
		 * {@code on-request} (ask when the model requests it)
		 */
		public Builder approvals(AppServerApprovalHandler handler, String askOn) {
			if (!"untrusted".equals(askOn) && !"on-request".equals(askOn))
				throw new IllegalArgumentException("Ask on untrusted or on-request");
			this.approvals = Objects.requireNonNull(handler);
			this.askingPolicy = askOn;
			return this;
		}

		/**
		 * App-server route: whether the operator's own Codex configuration applies (the
		 * default). False keeps it out of each thread as far as the app server allows:
		 * the account's default model and effort unless the session sets them, the
		 * operator's MCP servers disabled, and the apps and plugins features off. The
		 * operator's global {@code AGENTS.md} and exec-policy rules still apply. The
		 * login is unaffected.
		 */
		public Builder operatorSettings(boolean apply) {
			this.operatorSettings = apply;
			return this;
		}

		public CodexClientProvider build() {
			return new CodexClientProvider(this);
		}

	}

}
