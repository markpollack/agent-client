/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.codex;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.client.AgentClient;
import io.github.markpollack.agents.client.AgentClientEvent;
import io.github.markpollack.agents.client.AgentOperationException;
import io.github.markpollack.agents.client.DefaultAgentOptions;
import io.github.markpollack.agents.client.EventKind;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalDecision;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalRequest;
import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Codex's app-server route on the Client lifecycle, against a scripted app server. Each
 * process records its pid and every message it receives.
 */
class CodexAppServerRouteTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String SERVER = """
			#!/usr/bin/python3
			import json, os, sys, time
			here = os.getcwd()
			record = open(os.path.join(here, "record.jsonl"), "a")
			record.write(json.dumps({"pid": os.getpid()}) + "\\n"); record.flush()
			mode = open(os.path.join(here, "mode")).read().strip() if os.path.exists(os.path.join(here, "mode")) else "ok"
			def out(m):
			    sys.stdout.write(json.dumps(m) + "\\n"); sys.stdout.flush()
			def read():
			    line = sys.stdin.readline()
			    if not line: sys.exit(0)
			    m = json.loads(line); record.write(json.dumps(m) + "\\n"); record.flush(); return m
			policy = "never"; turns = 0
			while True:
			    m = read(); meth = m.get("method"); mid = m.get("id")
			    if meth == "initialize": out({"id": mid, "result": {"userAgent": "fake/0.166.0"}})
			    elif meth == "model/list": out({"id": mid, "result": {"data": [{"id": "other", "isDefault": False}, {"id": "account-default", "isDefault": True, "defaultReasoningEffort": "low", "defaultServiceTier": "flex"}]}})
			    elif meth == "config/read": out({"id": mid, "result": {"config": {"mcp_servers": {"operator_repl": {}, "docs": {}}}}})
			    elif meth in ("thread/start", "thread/resume"):
			        policy = m["params"]["approvalPolicy"]
			        out({"id": mid, "result": {"thread": {"id": m["params"].get("threadId", "thread-7")}}})
			    elif meth == "turn/start":
			        turns += 1; u = "turn-%d" % turns; t = m["params"]["threadId"]
			        out({"id": mid, "result": {"turn": {"id": u}}})
			        out({"method": "turn/started", "params": {"threadId": t, "turn": {"id": u}}})
			        if mode == "hang":
			            while read().get("method") != "turn/interrupt": pass
			            out({"method": "turn/completed", "params": {"threadId": t, "turn": {"id": u, "status": "interrupted", "error": None}}})
			            continue
			        if mode == "deaf":
			            while True: read()
			        if mode == "fail":
			            out({"method": "thread/tokenUsage/updated", "params": {"threadId": t, "turnId": u, "tokenUsage": {"last": {"totalTokens": 3}}}})
			            out({"method": "turn/completed", "params": {"threadId": t, "turn": {"id": u, "status": "failed", "error": {"message": "model refused"}}}})
			            continue
			        decision = "none"
			        if policy != "never":
			            out({"id": 100 + turns, "method": "item/commandExecution/requestApproval", "params": {"threadId": t, "turnId": u, "itemId": "c", "startedAtMs": 1, "command": "make"}})
			            while True:
			                a = read()
			                if a.get("id") == 100 + turns and "method" not in a: break
			            decision = a["result"]["decision"]
			        text = m["params"]["input"][0]["text"]
			        out({"method": "item/started", "params": {"threadId": t, "turnId": u, "item": {"type": "agentMessage", "id": "a"}}})
			        out({"method": "item/completed", "params": {"threadId": t, "turnId": u, "item": {"type": "agentMessage", "id": "a", "text": "answer:%s:%d:%s" % (text, turns, decision), "phase": "final_answer"}}})
			        out({"method": "turn/completed", "params": {"threadId": t, "turn": {"id": u, "status": "completed", "error": None}}})
			        if mode == "die-after-first": sys.exit(0)
			""";

	@TempDir
	Path home;

	private Path script;

	private CodexClientProvider.Builder provider() throws Exception {
		this.script = this.home.resolve("codex");
		Files.writeString(this.script, SERVER);
		Files.setPosixFilePermissions(this.script, PosixFilePermissions.fromString("rwx------"));
		return CodexClientProvider.builder()
			.route(CodexRoute.APP_SERVER)
			.codexPath(this.script.toString())
			.workingDirectory(this.home)
			.sandbox(SandboxMode.WORKSPACE_WRITE);
	}

	private DefaultAgentOptions.Builder options() {
		return DefaultAgentOptions.builder().workingDirectory(this.home.toString()).timeout(Duration.ofSeconds(10));
	}

	private List<JsonNode> record() throws Exception {
		return Files.readAllLines(this.home.resolve("record.jsonl")).stream().map(line -> {
			try {
				return JSON.readTree(line);
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();
	}

	private long processes() throws Exception {
		return record().stream().filter(m -> m.has("pid")).count();
	}

	@Test
	void aRetainedSessionKeepsOneProcessAndOneThreadAcrossTurns() throws Exception {
		var events = new CopyOnWriteArrayList<AgentClientEvent>();
		var provider = provider().build();
		assertThat(provider.route()).isEqualTo(CodexRoute.APP_SERVER);
		assertThat(provider.capabilities().progress().supported()).isTrue();
		try (var client = AgentClient.builder(provider).defaultOptions(options().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			var first = session.goal("one").onEvent(events::add).runAsync().result(Duration.ofSeconds(10));
			var second = session.goal("two").runAsync().result(Duration.ofSeconds(10));
			assertThat(first.getResult()).isEqualTo("answer:one:1:none");
			assertThat(second.getResult()).isEqualTo("answer:two:2:none");
			assertThat(session.providerReference()).hasValueSatisfying(reference -> {
				assertThat(reference.provider()).isEqualTo("codex");
				assertThat(reference.nativeId()).isEqualTo("thread-7");
			});
			session.close();
		}
		assertThat(processes()).isEqualTo(1);
		assertThat(record()).filteredOn(m -> "turn/start".equals(m.path("method").asText()))
			.extracting(m -> m.at("/params/threadId").asText())
			.containsExactly("thread-7", "thread-7");
		var start = record().stream()
			.filter(m -> "thread/start".equals(m.path("method").asText()))
			.findFirst()
			.orElseThrow();
		assertThat(start.at("/params/approvalPolicy").asText()).isEqualTo("never");
		assertThat(start.at("/params/sandbox").asText()).isEqualTo("workspace-write");
		assertThat(events).filteredOn(event -> event.kind() == EventKind.PROGRESS)
			.extracting(event -> event.data().get("messageType"))
			.contains("turn/started", "item/completed", "turn/completed");
	}

	@Test
	void withAutoApproveOffTheHandlerAnswersEveryRequest() throws Exception {
		var asked = new CopyOnWriteArrayList<AppServerApprovalRequest>();
		var provider = provider().approvals(request -> {
			asked.add(request);
			return AppServerApprovalDecision.ACCEPT;
		}, "untrusted").build();
		try (var client = AgentClient.builder(provider).build()) {
			var result = client.goal("build").workingDirectory(this.home).runAsync();
			// one-shot through the client's default options: auto-approve stays on
			assertThat(result.result(Duration.ofSeconds(10)).getResult()).isEqualTo("answer:build:1:none");
			var session = client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().autoApprove(false).build()));
			assertThat(session.goal("build").runAsync().result(Duration.ofSeconds(10)).getResult())
				.isEqualTo("answer:build:1:accept");
			session.close();
		}
		assertThat(asked).singleElement().satisfies(request -> {
			assertThat(request.command()).contains("make");
			assertThat(request.toolName()).isEqualTo("shell");
		});
	}

	@Test
	void autoApproveOffWithoutAHandlerIsRefusedBeforeAnyProcessStarts() throws Exception {
		try (var client = AgentClient.builder(provider().build()).build()) {
			assertThatThrownBy(() -> client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().autoApprove(false).build())))
				.isInstanceOf(AgentOperationException.class)
				.rootCause()
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("approval handler");
		}
		assertThat(this.home.resolve("record.jsonl")).doesNotExist();
	}

	@Test
	void afterTheProcessDiesTheNextTurnResumesTheThreadInANewOne() throws Exception {
		Files.writeString(this.home.resolve("mode"), "die-after-first");
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			assertThat(session.goal("one").runAsync().result(Duration.ofSeconds(10)).getResult())
				.isEqualTo("answer:one:1:none");
			Thread.sleep(300);
			assertThat(session.goal("two").runAsync().result(Duration.ofSeconds(10)).getResult())
				.isEqualTo("answer:two:1:none");
			session.close();
			assertThat(session.inspect().diagnostics()).anyMatch(line -> line.contains("resumed thread thread-7"));
		}
		assertThat(processes()).isEqualTo(2);
		assertThat(record()).filteredOn(m -> "thread/resume".equals(m.path("method").asText()))
			.singleElement()
			.satisfies(m -> assertThat(m.at("/params/threadId").asText()).isEqualTo("thread-7"));
	}

	@Test
	void cancellingATurnInterruptsIt() throws Exception {
		Files.writeString(this.home.resolve("mode"), "hang");
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			var execution = session.goal("forever").runAsync();
			long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
			while (record().stream().noneMatch(m -> "turn/start".equals(m.path("method").asText()))
					&& System.nanoTime() < deadline)
				Thread.sleep(20);
			Thread.sleep(200);
			assertThat(execution.cancel(true)).isTrue();
			var termination = execution.awaitTermination(Duration.ofSeconds(15));
			assertThat(termination.cleanupConfirmed()).isTrue();
			session.close();
		}
		assertThat(record()).extracting(m -> m.path("method").asText("")).contains("turn/interrupt");
	}

	@Test
	void unsupportedOptionsAreRefusedNotIgnored() throws Exception {
		try (var client = AgentClient.builder(provider().build()).build()) {
			assertThatThrownBy(() -> client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().maxTurns(3).build()))).rootCause()
				.isInstanceOf(UnsupportedOperationException.class);
			assertThatThrownBy(
					() -> client.sessions()
						.create(s -> s.workingDirectory(this.home)
							.options(options().mcpServerDefinitions(Map.of("old",
									new io.github.markpollack.agents.model.mcp.McpServerDefinition.SseDefinition(
											"https://mcp.example/sse")))
								.build())))
				.rootCause()
				.hasMessageContaining("SSE");
		}
	}

	@Test
	void instructionsMcpSchemaAndEffortReachTheThreadAndTurn() throws Exception {
		var servers = Map.<String, io.github.markpollack.agents.model.mcp.McpServerDefinition>of("docs",
				new io.github.markpollack.agents.model.mcp.McpServerDefinition.StdioDefinition("docs-mcp",
						List.of("--x"), Map.of("K", "v")),
				"web", new io.github.markpollack.agents.model.mcp.McpServerDefinition.HttpDefinition(
						"https://mcp.example/x", Map.of("H", "1")));
		var options = options().systemInstructions("Answer in French.")
			.mcpServerDefinitions(servers)
			.jsonSchema(Map.of("type", "object"))
			.effort("low")
			.environmentVariables(Map.of("EXTRA", "1"))
			.model("m")
			.build();
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options));
			var response = session.goal("go").runAsync().result(Duration.ofSeconds(10));
			assertThat(response.getResult()).isEqualTo("answer:go:1:none");
			assertThat(session.inspect().providerReference()).isPresent();
			session.close();
		}
		var start = first("thread/start");
		assertThat(start.at("/params/developerInstructions").asText()).isEqualTo("Answer in French.");
		assertThat(start.at("/params/model").asText()).isEqualTo("m");
		assertThat(start.at("/params/config/mcp_servers/docs/command").asText()).isEqualTo("docs-mcp");
		assertThat(start.at("/params/config/mcp_servers/web/http_headers/H").asText()).isEqualTo("1");
		var turn = first("turn/start");
		assertThat(turn.at("/params/effort").asText()).isEqualTo("low");
		assertThat(turn.at("/params/outputSchema/type").asText()).isEqualTo("object");
	}

	@Test
	void withoutOperatorSettingsTheThreadGetsTheAccountDefaultsAndNoOperatorServers() throws Exception {
		var servers = Map.<String, io.github.markpollack.agents.model.mcp.McpServerDefinition>of("docs",
				new io.github.markpollack.agents.model.mcp.McpServerDefinition.StdioDefinition("docs-mcp", List.of(),
						Map.of()));
		try (var client = AgentClient.builder(provider().operatorSettings(false).build()).build()) {
			var session = client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().mcpServerDefinitions(servers).build()));
			assertThat(session.goal("go").runAsync().result(Duration.ofSeconds(10)).getResult())
				.isEqualTo("answer:go:1:none");
			session.close();
		}
		assertThat(record()).extracting(m -> m.path("method").asText(""))
			.containsSubsequence("initialize", "model/list", "config/read", "thread/start");
		var start = first("thread/start");
		assertThat(start.at("/params/model").asText()).isEqualTo("account-default");
		assertThat(start.at("/params/config/model_reasoning_effort").asText()).isEqualTo("low");
		assertThat(start.at("/params/config/service_tier").asText()).isEqualTo("flex");
		assertThat(start.at("/params/config/features/apps").asBoolean(true)).isFalse();
		assertThat(start.at("/params/config/features/plugins").asBoolean(true)).isFalse();
		assertThat(start.at("/params/config/mcp_servers/operator_repl/enabled").asBoolean(true)).isFalse();
		assertThat(start.at("/params/config/mcp_servers/docs/command").asText()).isEqualTo("docs-mcp");
	}

	@Test
	void withoutOperatorSettingsTheSessionsOwnModelAndEffortStay() throws Exception {
		try (var client = AgentClient.builder(provider().operatorSettings(false).build()).build()) {
			var session = client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().model("mine").effort("high").build()));
			session.goal("go").runAsync().result(Duration.ofSeconds(10));
			session.close();
		}
		var start = first("thread/start");
		assertThat(start.at("/params/model").asText()).isEqualTo("mine");
		assertThat(start.at("/params/config/model_reasoning_effort").asText()).isEqualTo("high");
		assertThat(first("turn/start").at("/params/effort").asText()).isEqualTo("high");
	}

	@Test
	void byDefaultTheOperatorsSettingsApplyAndNothingIsRead() throws Exception {
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			session.goal("go").runAsync().result(Duration.ofSeconds(10));
			session.close();
		}
		assertThat(record()).extracting(m -> m.path("method").asText("")).doesNotContain("model/list", "config/read");
		assertThat(first("thread/start").at("/params/config").isMissingNode()).isTrue();
	}

	@Test
	void aFailedTurnIsAnUnsuccessfulResponse() throws Exception {
		Files.writeString(this.home.resolve("mode"), "fail");
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			var response = session.goal("x").runAsync().result(Duration.ofSeconds(10));
			assertThat(response.isSuccessful()).isFalse();
			assertThat(response.getResult()).isEqualTo("model refused");
			session.close();
			assertThat(session.inspect().diagnostics()).anyMatch(line -> line.contains("did not complete"));
		}
	}

	@Test
	void aTurnPastItsTimeoutFailsTheExecution() throws Exception {
		Files.writeString(this.home.resolve("mode"), "hang");
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions()
				.create(s -> s.workingDirectory(this.home).options(options().timeout(Duration.ofSeconds(1)).build()));
			var execution = session.goal("x").runAsync();
			assertThatThrownBy(() -> execution.result(Duration.ofSeconds(20)))
				.isInstanceOf(io.github.markpollack.agents.client.AgentExecutionException.class)
				.hasMessageContaining("did not end within");
			session.close();
		}
		assertThat(record()).extracting(m -> m.path("method").asText("")).contains("turn/interrupt");
	}

	@Test
	void aTurnThatIgnoresTheInterruptIsEndedByClosingTheProcess() throws Exception {
		Files.writeString(this.home.resolve("mode"), "deaf");
		try (var client = AgentClient.builder(provider().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			var execution = session.goal("x").runAsync();
			long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
			while (record().stream().noneMatch(m -> "turn/start".equals(m.path("method").asText()))
					&& System.nanoTime() < deadline)
				Thread.sleep(20);
			Thread.sleep(200);
			execution.cancel(false);
			assertThat(execution.awaitTermination(Duration.ofSeconds(30)).cleanupConfirmed()).isTrue();
			session.close();
		}
	}

	@Test
	void anUntimedProviderAndABadTimeout() throws Exception {
		try (var client = AgentClient.builder(provider().withoutExecutionTimeout().build()).build()) {
			var session = client.sessions().create(s -> s.workingDirectory(this.home).options(options().build()));
			assertThat(session.goal("x").runAsync().result(Duration.ofSeconds(10)).getResult())
				.isEqualTo("answer:x:1:none");
			session.close();
		}
		var settings = new CodexAppServerSettings("codex", this.home, SandboxMode.READ_ONLY, null, "untrusted", false,
				true);
		assertThatThrownBy(() -> settings.timeout(options().timeout(Duration.ZERO).build()))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(settings.timeout(DefaultAgentOptions.builder().build())).isEqualTo(Duration.ofMinutes(10));
		assertThat(settings.directory(DefaultAgentOptions.builder().build())).isEqualTo(this.home);
		assertThatThrownBy(() -> CodexClientProvider.builder().approvals(request -> null, "always"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private JsonNode first(String method) throws Exception {
		return record().stream().filter(m -> method.equals(m.path("method").asText())).findFirst().orElseThrow();
	}

	@Test
	void theExecRouteStaysTheDefault() {
		assertThat(CodexClientProvider.builder().build().route()).isEqualTo(CodexRoute.EXEC);
	}

}
