/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.codex;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalHandler;
import io.github.markpollack.agents.codexsdk.appserver.AppServerThreadSpec;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.model.mcp.McpServerDefinition;

/**
 * The app-server route's fixed settings and how a session's options map onto a thread.
 *
 * <p>
 * Auto-approve (the default) asks nothing: approval policy {@code never}. Turning it off
 * needs an approval handler, which then answers every request under the configured
 * policy; without a handler the session is refused before any process starts. System
 * instructions become developer instructions; MCP servers are registered for the thread
 * only; a JSON schema constrains each turn's final message. Max turns, extras and SSE MCP
 * servers have no app-server form and are refused. With {@code operatorSettings} false,
 * each thread keeps the operator's Codex configuration out as far as the app server
 * allows (see {@code AppServerThreadSpec.withoutOperatorSettings}).
 */
record CodexAppServerSettings(String executable, Path directory, SandboxMode sandbox,
		AppServerApprovalHandler approvals, String askingPolicy, boolean untimed, boolean operatorSettings) {

	CodexAppServerSettings {
		Objects.requireNonNull(executable);
		Objects.requireNonNull(directory);
		Objects.requireNonNull(sandbox);
		Objects.requireNonNull(askingPolicy);
	}

	Path directory(AgentOptions options) {
		return (options.getWorkingDirectory() == null ? this.directory : Path.of(options.getWorkingDirectory()))
			.toAbsolutePath()
			.normalize();
	}

	Duration timeout(AgentOptions options) {
		if (this.untimed)
			return Duration.ofDays(365);
		var timeout = options.getTimeout() == null ? Duration.ofMinutes(3) : options.getTimeout();
		if (timeout.isNegative() || timeout.isZero())
			throw new IllegalArgumentException("Positive timeout required");
		return timeout;
	}

	Map<String, String> environment(AgentOptions options) {
		return options.getEnvironmentVariables() == null ? Map.of() : options.getEnvironmentVariables();
	}

	/** Refuse what the route cannot honour, before any process starts. */
	AppServerThreadSpec thread(AgentOptions options) {
		refuseUnsupported(options);
		var spec = AppServerThreadSpec.builder(directory(options))
			.model(options.getModel())
			.sandbox(this.sandbox)
			.approvalPolicy(options.isAutoApprove() ? "never" : this.askingPolicy);
		String instructions = options.getSystemInstructions();
		if (instructions != null && !instructions.isBlank())
			spec.developerInstructions(instructions);
		options.getMcpServerDefinitions().forEach((name, server) -> mcp(spec, name, server));
		return spec.build();
	}

	private void refuseUnsupported(AgentOptions options) {
		if (options.getMaxTurns() != null || !options.getExtras().isEmpty())
			throw new UnsupportedOperationException("Codex app-server route supports no max turns or provider extras");
		if (!options.isAutoApprove() && this.approvals == null)
			throw new UnsupportedOperationException(
					"Codex app-server route needs an approval handler when auto-approve is off");
	}

	private static void mcp(AppServerThreadSpec.Builder spec, String name, McpServerDefinition server) {
		switch (server) {
			case McpServerDefinition.StdioDefinition stdio ->
				spec.mcpStdioServer(name, stdio.command(), stdio.args(), stdio.env());
			case McpServerDefinition.HttpDefinition http -> spec.mcpHttpServer(name, http.url(), http.headers());
			case McpServerDefinition.SseDefinition sse ->
				throw new UnsupportedOperationException("Codex app-server route has no SSE MCP transport: " + name);
		}
	}

}
