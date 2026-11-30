/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.codexsdk.CodexClient;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalDecision;
import io.github.markpollack.agents.codexsdk.types.ApprovalPolicy;
import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.model.AgentResponse;
import io.github.markpollack.agents.model.AgentTaskRequest;
import io.github.markpollack.agents.model.mcp.McpServerDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The blocking model on the app-server route, against a scripted app server that records
 * what it receives and answers with what it was told.
 */
class CodexAppServerRouteTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String SERVER = """
			#!/usr/bin/python3
			import json, os, sys
			record = open(os.path.join(os.getcwd(), "record.jsonl"), "a")
			def out(m):
			    sys.stdout.write(json.dumps(m) + "\\n"); sys.stdout.flush()
			def read():
			    line = sys.stdin.readline()
			    if not line: sys.exit(0)
			    m = json.loads(line); record.write(json.dumps(m) + "\\n"); record.flush(); return m
			while True:
			    m = read(); meth = m.get("method"); mid = m.get("id")
			    if meth == "initialize": out({"id": mid, "result": {"userAgent": "fake/0.166.0"}})
			    elif meth == "thread/start": out({"id": mid, "result": {"thread": {"id": "t1"}}})
			    elif meth == "turn/start":
			        out({"id": mid, "result": {"turn": {"id": "u1"}}})
			        out({"id": 0, "method": "item/fileChange/requestApproval", "params": {"threadId": "t1", "turnId": "u1", "itemId": "f1", "startedAtMs": 1}})
			        while True:
			            a = read()
			            if a.get("id") == 0 and "method" not in a: break
			        open(os.path.join(os.getcwd(), "made.txt"), "w").write(a["result"]["decision"])
			        out({"method": "item/completed", "params": {"threadId": "t1", "turnId": "u1", "item": {"type": "agentMessage", "text": "done", "phase": "final_answer"}}})
			        out({"method": "turn/completed", "params": {"threadId": "t1", "turn": {"id": "u1", "status": os.environ.get("FAKE_STATUS", "completed"), "error": {"message": "boom"} if os.environ.get("FAKE_STATUS") else None}}})
			""";

	@TempDir
	Path dir;

	private Path record;

	private CodexAgentModel model(CodexAgentOptions options, AppServerApprovalDecision answer) throws Exception {
		Path script = this.dir.resolve("codex");
		Files.writeString(script, SERVER);
		Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
		this.record = this.dir.resolve("ws").resolve("record.jsonl");
		CodexAgentOptions withPath = CodexAgentOptions.builder()
			.route(options.getRoute())
			.executablePath(script.toString())
			.approvalPolicy(options.getApprovalPolicy())
			.fullAuto(options.isFullAuto())
			.sandboxMode(options.getSandboxMode())
			.timeout(Duration.ofSeconds(20))
			.build();
		return new CodexAgentModel(
				CodexClient.create(io.github.markpollack.agents.codexsdk.types.ExecuteOptions.builder().build(),
						this.dir, script.toString()),
				withPath, null, answer == null ? null : request -> answer);
	}

	private AgentTaskRequest request(Path workspace, AgentOptions options) {
		var builder = AgentTaskRequest.builder("make a file", workspace);
		if (options != null)
			builder.options(options);
		return builder.build();
	}

	private List<JsonNode> sent() throws Exception {
		return Files.readAllLines(this.record).stream().map(line -> {
			try {
				return JSON.readTree(line);
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();
	}

	private JsonNode threadStart() throws Exception {
		return sent().stream()
			.filter(m -> "thread/start".equals(m.path("method").asText()))
			.findFirst()
			.orElseThrow()
			.path("params");
	}

	@Test
	void aCallRunsOneTurnAndReportsTheRoute() throws Exception {
		Path workspace = Files.createDirectories(this.dir.resolve("ws"));
		var model = model(CodexAgentOptions.builder().route(CodexRoute.APP_SERVER).build(), null);
		AgentResponse response = model.call(request(workspace, null));

		assertThat(response.getResult().getOutput()).isEqualTo("done");
		assertThat(response.getResult().getMetadata().getFinishReason()).isEqualTo("SUCCESS");
		assertThat(response.getMetadata().getSessionId()).isEqualTo("t1");
		assertThat(response.getMetadata().getProviderFields()).containsEntry("route", "app-server")
			.containsEntry("approvals", 1);
		// fullAuto by default: workspace-write, and with no handler nothing is asked
		assertThat(threadStart().path("sandbox").asText()).isEqualTo("workspace-write");
		assertThat(threadStart().path("approvalPolicy").asText()).isEqualTo("never");
		assertThat(threadStart().path("cwd").asText()).isEqualTo(workspace.toString());
		// an unexpected approval without a handler is declined, never approved
		assertThat(Files.readString(workspace.resolve("made.txt"))).isEqualTo("decline");
	}

	@Test
	void aHandlerAnswersAndThePolicyAsks() throws Exception {
		Path workspace = Files.createDirectories(this.dir.resolve("ws"));
		var model = model(CodexAgentOptions.builder()
			.route(CodexRoute.APP_SERVER)
			.approvalPolicy(ApprovalPolicy.ALWAYS)
			.fullAuto(false)
			.sandboxMode(SandboxMode.READ_ONLY)
			.build(), AppServerApprovalDecision.ACCEPT);
		model.call(request(workspace, null));
		assertThat(threadStart().path("approvalPolicy").asText()).isEqualTo("untrusted");
		assertThat(threadStart().path("sandbox").asText()).isEqualTo("read-only");
		assertThat(Files.readString(workspace.resolve("made.txt"))).isEqualTo("accept");
	}

	@Test
	void instructionsAndMcpServersGoToTheThread() throws Exception {
		Path workspace = Files.createDirectories(this.dir.resolve("ws"));
		var model = model(CodexAgentOptions.builder().route(CodexRoute.APP_SERVER).build(), null);
		AgentOptions portable = portable("Answer in French.",
				Map.of("docs", new McpServerDefinition.StdioDefinition("docs-mcp", List.of("--x"), Map.of("K", "v")),
						"web", new McpServerDefinition.HttpDefinition("https://mcp.example/x", Map.of("H", "1"))));
		model.call(request(workspace, portable));
		JsonNode params = threadStart();
		assertThat(params.path("developerInstructions").asText()).isEqualTo("Answer in French.");
		assertThat(params.at("/config/mcp_servers/docs/command").asText()).isEqualTo("docs-mcp");
		assertThat(params.at("/config/mcp_servers/docs/env/K").asText()).isEqualTo("v");
		assertThat(params.at("/config/mcp_servers/web/http_headers/H").asText()).isEqualTo("1");
		assertThat(sent().stream()
			.filter(m -> "turn/start".equals(m.path("method").asText()))
			.findFirst()
			.orElseThrow()
			.at("/params/input/0/text")
			.asText()).isEqualTo("make a file");
	}

	@Test
	void anSseServerIsRefusedBeforeAnyProcessStarts() throws Exception {
		Path workspace = Files.createDirectories(this.dir.resolve("ws"));
		var model = model(CodexAgentOptions.builder().route(CodexRoute.APP_SERVER).build(), null);
		AgentResponse response = model.call(request(workspace,
				portable(null, Map.of("old", new McpServerDefinition.SseDefinition("https://mcp.example/sse")))));
		assertThat(response.getResult().getMetadata().getFinishReason()).isEqualTo("ERROR");
		assertThat(response.getResult().getOutput()).contains("SSE");
		assertThat(this.record).doesNotExist();
	}

	@Test
	void theExecRouteStaysTheDefault() {
		assertThat(CodexAgentOptions.builder().build().getRoute()).isEqualTo(CodexRoute.EXEC);
	}

	private AgentOptions portable(String instructions, Map<String, McpServerDefinition> servers) {
		return new AgentOptions() {
			@Override
			public String getWorkingDirectory() {
				return null;
			}

			@Override
			public Duration getTimeout() {
				return null;
			}

			@Override
			public Map<String, String> getEnvironmentVariables() {
				return Map.of();
			}

			@Override
			public String getModel() {
				return null;
			}

			@Override
			public String getSystemInstructions() {
				return instructions;
			}

			@Override
			public Map<String, McpServerDefinition> getMcpServerDefinitions() {
				return servers;
			}
		};
	}

}
