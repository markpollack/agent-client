/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalHandler;
import io.github.markpollack.agents.codexsdk.appserver.AppServerThreadSpec;
import io.github.markpollack.agents.codexsdk.appserver.AppServerTurnResult;
import io.github.markpollack.agents.codexsdk.appserver.CodexAppServer;
import io.github.markpollack.agents.codexsdk.types.ApprovalPolicy;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import io.github.markpollack.agents.model.AgentGeneration;
import io.github.markpollack.agents.model.AgentGenerationMetadata;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.model.AgentResponse;
import io.github.markpollack.agents.model.AgentResponseMetadata;
import io.github.markpollack.agents.model.AgentTaskRequest;
import io.github.markpollack.agents.model.mcp.McpServerDefinition;

/**
 * One blocking call on the app-server route: start {@code codex app-server}, start a
 * thread in the request's directory, run one turn, close the process.
 *
 * <p>
 * The options map as follows. Sandbox: {@code dangerouslyBypassSandbox} gives
 * {@code danger-full-access}; {@code fullAuto} gives {@code workspace-write}; otherwise
 * the configured sandbox mode. Approvals: with an approval handler, {@code SMART} asks
 * {@code on-request} and {@code ALWAYS} asks {@code untrusted}; {@code NEVER}, or no
 * handler, asks nothing. System instructions become the thread's developer instructions.
 * MCP servers are registered for this thread only. The git check does not apply to the
 * app server. Additional directories and SSE MCP servers have no app-server form and are
 * refused.
 */
final class CodexAppServerCall {

	private static final ObjectMapper JSON = new ObjectMapper();

	private CodexAppServerCall() {
	}

	static AgentResponse call(AgentTaskRequest request, CodexAgentOptions options, AppServerApprovalHandler approvals)
			throws IOException, InterruptedException, TimeoutException {
		Instant start = Instant.now();
		if (!options.getAdditionalDirectories().isEmpty())
			throw new UnsupportedOperationException("Codex app-server route has no additional writable directories");
		Path cwd = request.workingDirectory().toAbsolutePath().normalize();
		AppServerThreadSpec spec = spec(cwd, options, request.options(), approvals != null);
		Map<String, String> environment = request.options() == null ? Map.of()
				: request.options().getEnvironmentVariables();
		String executable = options.getExecutablePath() != null ? options.getExecutablePath() : "codex";
		try (var server = CodexAppServer.start(executable, cwd, environment, approvals)) {
			String thread = server.startThread(spec);
			AppServerTurnResult result = server.runTurn(thread, request.goal(), options.getReasoningEffort(),
					outputSchema(options, request.options()), null, options.getTimeout());
			return response(result, options.getModel(), Duration.between(start, Instant.now()), server.userAgent());
		}
	}

	static AppServerThreadSpec spec(Path cwd, CodexAgentOptions options, AgentOptions portable, boolean asking) {
		var spec = AppServerThreadSpec.builder(cwd)
			.model(options.getModel())
			.sandbox(sandbox(options))
			.approvalPolicy(asking ? policy(options.getApprovalPolicy()) : "never");
		if (portable != null && portable.getSystemInstructions() != null && !portable.getSystemInstructions().isBlank())
			spec.developerInstructions(portable.getSystemInstructions());
		if (portable != null)
			portable.getMcpServerDefinitions().forEach((name, server) -> {
				switch (server) {
					case McpServerDefinition.StdioDefinition stdio ->
						spec.mcpStdioServer(name, stdio.command(), stdio.args(), stdio.env());
					case McpServerDefinition.HttpDefinition http ->
						spec.mcpHttpServer(name, http.url(), http.headers());
					case McpServerDefinition.SseDefinition sse -> throw new UnsupportedOperationException(
							"Codex app-server route has no SSE MCP transport: " + name);
				}
			});
		return spec.build();
	}

	static SandboxMode sandbox(CodexAgentOptions options) {
		if (options.isDangerouslyBypassSandbox())
			return SandboxMode.DANGER_FULL_ACCESS;
		if (options.isFullAuto())
			return SandboxMode.WORKSPACE_WRITE;
		return options.getSandboxMode() != null ? options.getSandboxMode() : SandboxMode.READ_ONLY;
	}

	static String policy(ApprovalPolicy policy) {
		if (policy == null)
			return "never";
		return switch (policy) {
			case NEVER -> "never";
			case SMART -> "on-request";
			case ALWAYS -> "untrusted";
		};
	}

	private static Map<String, Object> outputSchema(CodexAgentOptions options, AgentOptions portable)
			throws IOException {
		if (options.getOutputSchema() != null)
			return JSON.readValue(Files.readString(options.getOutputSchema()), new TypeReference<>() {
			});
		if (portable != null && portable.getJsonSchema() != null && !portable.getJsonSchema().isEmpty())
			return portable.getJsonSchema();
		return null;
	}

	static AgentResponse response(AppServerTurnResult result, String model, Duration duration, String userAgent) {
		String finish = result.completed() ? "SUCCESS" : "ERROR";
		String output = result.completed() ? result.finalText()
				: result.error().orElse("Codex turn " + result.status());
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("route", "app-server");
		fields.put("threadId", result.threadId());
		fields.put("turnId", result.turnId() == null ? "" : result.turnId());
		fields.put("status", result.status());
		fields.put("successful", result.completed());
		fields.put("approvals", result.approvals());
		fields.put("items", result.items().size());
		fields.put("userAgent", userAgent);
		result.tokenUsage()
			.ifPresent(usage -> fields.put("tokenUsage",
					JSON.convertValue(usage, new TypeReference<Map<String, Object>>() {
					})));
		var generation = new AgentGeneration(output, new AgentGenerationMetadata(finish,
				Map.of("route", "app-server", "status", result.status(), "sessionId", result.threadId())));
		var metadata = AgentResponseMetadata.builder()
			.model(model != null ? model : "codex-default")
			.duration(duration)
			.sessionId(result.threadId())
			.providerFields(Map.copyOf(fields))
			.build();
		return new AgentResponse(List.of(generation), metadata);
	}

}
