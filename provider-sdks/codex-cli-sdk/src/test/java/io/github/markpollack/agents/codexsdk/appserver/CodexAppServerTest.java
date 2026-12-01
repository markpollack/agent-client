/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The client against a scripted app server that speaks the pinned protocol: handshake, a
 * thread, a turn with streamed items and approval requests, and the endings a turn can
 * have. The script records every message it receives.
 */
class CodexAppServerTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String SERVER = """
			#!/usr/bin/python3
			import json, os, sys, time, subprocess
			mode = os.environ.get("FAKE_MODE", "ok")
			record = open(os.environ["FAKE_RECORD"], "a")
			if mode == "child":
			    subprocess.Popen(["sleep", "300"])
			def out(m):
			    sys.stdout.write(json.dumps(m) + "\\n"); sys.stdout.flush()
			def note(method, params):
			    out({"method": method, "params": params})
			pending = {}
			def read():
			    line = sys.stdin.readline()
			    if not line:
			        sys.exit(0)
			    m = json.loads(line)
			    record.write(json.dumps(m) + "\\n"); record.flush()
			    return m
			def await_answer(rid):
			    while True:
			        m = read()
			        if m.get("id") == rid and "method" not in m:
			            return m
			T = "thread-1"; U = "turn-1"
			while True:
			    m = read()
			    meth = m.get("method"); mid = m.get("id")
			    if meth == "initialize":
			        out({"id": mid, "result": {"userAgent": "fake/0.166.0"}})
			    elif meth == "model/list":
			        data = [] if mode == "no-default" else [{"id": "a", "isDefault": False}, {"id": "b", "isDefault": True, "defaultReasoningEffort": "low", "defaultServiceTier": None}]
			        out({"id": mid, "result": {"data": data}})
			    elif meth == "config/read":
			        cfg = {} if mode == "no-default" else {"mcp_servers": {"node_repl": {"command": "secret-value"}}}
			        out({"id": mid, "result": {"config": cfg}})
			    elif meth in ("thread/start", "thread/resume"):
			        out({"id": mid, "result": {"thread": {"id": m["params"].get("threadId", T)}}})
			    elif meth == "turn/start":
			        out({"id": mid, "result": {"turn": {"id": U, "status": "inProgress"}}})
			        note("turn/started", {"threadId": T, "turn": {"id": U}})
			        if mode == "hang":
			            while True:
			                m = read()
			                if m.get("method") == "turn/interrupt":
			                    note("turn/completed", {"threadId": T, "turn": {"id": U, "status": "interrupted", "error": None}})
			                    break
			            continue
			        if mode == "die":
			            sys.exit(3)
			        if mode == "patch":
			            note("item/started", {"threadId": T, "turnId": U, "item": {"type": "fileChange", "id": "p1", "status": "inProgress", "changes": [{"path": "/w/notes.md", "kind": {"type": "update", "move_path": None}, "diff": "@@ -1 +1 @@\\n-old\\n+new\\n"}, {"path": "/w/draft.md", "kind": {"type": "add"}, "diff": "Draft\\n"}]}})
			            out({"id": 0, "method": "item/fileChange/requestApproval", "params": {"threadId": T, "turnId": U, "itemId": "p1", "startedAtMs": 1, "reason": None, "grantRoot": None}})
			            await_answer(0)
			            out({"id": 1, "method": "applyPatchApproval", "params": {"conversationId": T, "callId": "p2", "fileChanges": {"/w/gone.md": {"type": "delete", "content": "bye\\n"}, "/w/moved.md": {"type": "update", "unified_diff": "@@ -1 +1 @@\\n-a\\n+b\\n", "move_path": "/w/new.md"}}}})
			            await_answer(1)
			            note("turn/completed", {"threadId": T, "turn": {"id": U, "status": "completed", "error": None}})
			            continue
			        note("item/started", {"threadId": T, "turnId": U, "item": {"type": "commandExecution", "id": "c1"}})
			        out({"id": 0, "method": "item/commandExecution/requestApproval", "params": {"threadId": T, "turnId": U, "itemId": "c1", "startedAtMs": 1, "command": "rm -rf build", "cwd": "/w", "reason": "clean"}})
			        a = await_answer(0)
			        out({"id": 1, "method": "item/tool/requestUserInput", "params": {"threadId": T, "turnId": U}})
			        b = await_answer(1)
			        note("item/completed", {"threadId": T, "turnId": U, "item": {"type": "commandExecution", "id": "c1", "status": "completed" if a["result"]["decision"] == "accept" else "declined"}})
			        note("item/completed", {"threadId": T, "turnId": U, "item": {"type": "agentMessage", "id": "m1", "text": "working", "phase": "commentary"}})
			        note("item/completed", {"threadId": T, "turnId": U, "item": {"type": "agentMessage", "id": "m2", "text": "decision=" + a["result"]["decision"], "phase": "final_answer"}})
			        note("thread/tokenUsage/updated", {"threadId": T, "turnId": U, "tokenUsage": {"last": {"totalTokens": 7}}})
			        note("item/completed", {"threadId": "other", "turnId": "x", "item": {"type": "agentMessage", "text": "not mine", "phase": "final_answer"}})
			        note("turn/completed", {"threadId": T, "turn": {"id": U, "status": "completed", "error": None}})
			""";

	@TempDir
	Path dir;

	private Path record;

	private CodexAppServer start(String mode, AppServerApprovalHandler handler) throws IOException {
		Path script = this.dir.resolve("codex");
		Files.writeString(script, SERVER);
		Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
		this.record = this.dir.resolve("record.jsonl");
		return CodexAppServer.start(script.toString(), this.dir,
				Map.of("FAKE_MODE", mode, "FAKE_RECORD", this.record.toString()), handler);
	}

	private List<JsonNode> received() throws IOException {
		return Files.readAllLines(this.record).stream().map(line -> {
			try {
				return JSON.readTree(line);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();
	}

	@Test
	void aTurnStreamsItsItemsAndAsksTheHandler() throws Exception {
		var asked = new CopyOnWriteArrayList<AppServerApprovalRequest>();
		var events = new CopyOnWriteArrayList<AppServerEvent>();
		try (var server = start("ok", request -> {
			asked.add(request);
			return AppServerApprovalDecision.ACCEPT;
		})) {
			assertThat(server.userAgent()).isEqualTo("fake/0.166.0");
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir)
				.approvalPolicy("untrusted")
				.sandbox(SandboxMode.WORKSPACE_WRITE)
				.build());
			var result = server.runTurn(thread, "clean up", null, null, events::add, Duration.ofSeconds(20));

			assertThat(result.completed()).isTrue();
			assertThat(result.turnId()).isEqualTo("turn-1");
			assertThat(result.finalText()).isEqualTo("decision=accept");
			assertThat(result.approvals()).isEqualTo(1);
			assertThat(result.tokenUsage())
				.hasValueSatisfying(u -> assertThat(u.path("last").path("totalTokens").asInt()).isEqualTo(7));
			assertThat(result.items()).extracting(item -> item.path("id").asText()).containsExactly("c1", "m1", "m2");
			assertThat(asked).singleElement().satisfies(request -> {
				assertThat(request.kind()).isEqualTo(AppServerApprovalRequest.Kind.COMMAND);
				assertThat(request.toolName()).isEqualTo("shell");
				assertThat(request.command()).contains("rm -rf build");
				assertThat(request.cwd()).contains("/w");
				assertThat(request.reason()).contains("clean");
			});
			assertThat(events).extracting(AppServerEvent::method)
				.containsSubsequence("turn/started", "item/started", "item/completed", "turn/completed")
				.doesNotContainNull();
			assertThat(events).noneMatch(event -> event.threadId().filter("other"::equals).isPresent());
		}
		var sent = received();
		assertThat(sent).extracting(m -> m.path("method").asText(""))
			.containsSubsequence("initialize", "initialized", "thread/start", "turn/start");
		assertThat(sent.stream().filter(m -> m.path("id").asInt(-1) == 1 && !m.has("method")).findFirst())
			.hasValueSatisfying(m -> assertThat(m.path("error").path("code").asInt()).isEqualTo(-32601));
	}

	@Test
	void aFileChangeApprovalCarriesTheChangesItsItemAnnounced() throws Exception {
		var asked = new CopyOnWriteArrayList<AppServerApprovalRequest>();
		try (var server = start("patch", request -> {
			asked.add(request);
			return AppServerApprovalDecision.ACCEPT;
		})) {
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir).build());
			assertThat(server.runTurn(thread, "edit", null, null, null, Duration.ofSeconds(20)).completed()).isTrue();
		}
		assertThat(asked).hasSize(2);
		var v2 = asked.get(0);
		assertThat(v2.method()).isEqualTo("item/fileChange/requestApproval");
		assertThat(v2.toolName()).isEqualTo("apply_patch");
		assertThat(v2.changes()).containsExactly(
				new AppServerFileChange("/w/notes.md", AppServerFileChange.Type.UPDATE, "@@ -1 +1 @@\n-old\n+new\n",
						Optional.empty()),
				new AppServerFileChange("/w/draft.md", AppServerFileChange.Type.ADD, "Draft\n", Optional.empty()));
		var legacy = asked.get(1);
		assertThat(legacy.method()).isEqualTo("applyPatchApproval");
		assertThat(legacy.changes()).containsExactly(
				new AppServerFileChange("/w/gone.md", AppServerFileChange.Type.DELETE, "bye\n", Optional.empty()),
				new AppServerFileChange("/w/moved.md", AppServerFileChange.Type.UPDATE, "@@ -1 +1 @@\n-a\n+b\n",
						Optional.of("/w/new.md")));
		assertThat(v2.plainParams()).containsEntry("itemId", "p1").containsEntry("threadId", "thread-1");
		assertThat(v2.plainParams().get("reason")).isNull();
		assertThat(legacy.plainParams().get("fileChanges")).isInstanceOf(Map.class);
	}

	@Test
	void anApprovalForAnItemTheTurnNeverAnnouncedHasNoChanges() {
		var request = AppServerApprovals
			.request("item/fileChange/requestApproval",
					JSON.createObjectNode().put("threadId", "t").put("itemId", "unknown"))
			.orElseThrow();
		var collector = new AppServerTurnCollector("t", event -> {
		});
		assertThat(collector.withChanges(request).changes()).isEmpty();
		var command = AppServerApprovals
			.request("item/commandExecution/requestApproval", JSON.createObjectNode().put("command", "ls"))
			.orElseThrow();
		assertThat(collector.withChanges(command)).isSameAs(command);
		assertThat(new AppServerApprovalRequest(AppServerApprovalRequest.Kind.COMMAND, "m", "t", "u", "i",
				Optional.empty(), Optional.empty(), Optional.empty(), null)
			.plainParams()).isEmpty();
	}

	@Test
	void withoutAHandlerEveryApprovalIsDeclined() throws Exception {
		try (var server = start("ok", null)) {
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir).build());
			var result = server.runTurn(thread, "clean up", null, null, null, Duration.ofSeconds(20));
			assertThat(result.finalText()).isEqualTo("decision=decline");
		}
	}

	@Test
	void aHandlerThatThrowsDeclines() throws Exception {
		try (var server = start("ok", request -> {
			throw new IllegalStateException("no person available");
		})) {
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir).build());
			assertThat(server.runTurn(thread, "x", null, null, null, Duration.ofSeconds(20)).finalText())
				.isEqualTo("decision=decline");
		}
	}

	@Test
	void aTurnThatOutlivesItsWaitIsInterrupted() throws Exception {
		try (var server = start("hang", null)) {
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir).build());
			assertThatThrownBy(() -> server.runTurn(thread, "x", null, null, null, Duration.ofMillis(500)))
				.isInstanceOf(TimeoutException.class);
		}
		assertThat(received()).extracting(m -> m.path("method").asText("")).contains("turn/interrupt");
	}

	@Test
	void aProcessThatDiesFailsTheTurn() throws Exception {
		try (var server = start("die", null)) {
			String thread = server.startThread(AppServerThreadSpec.builder(this.dir).build());
			assertThatThrownBy(() -> server.runTurn(thread, "x", null, null, null, Duration.ofSeconds(20)))
				.isInstanceOf(AppServerException.class)
				.hasMessageContaining("exited");
			assertThat(server.isAlive()).isFalse();
		}
	}

	@Test
	void closeEndsTheProcessAndTheChildrenItStarted() throws Exception {
		var server = start("child", null);
		server.startThread(AppServerThreadSpec.builder(this.dir).build());
		var children = ProcessHandle.of(server.pid()).orElseThrow().descendants().toList();
		assertThat(children).isNotEmpty();
		server.close();
		assertThat(server.terminated()).isTrue();
		assertThat(children).noneMatch(ProcessHandle::isAlive);
	}

	@Test
	void theOperatorConfigNamesTheAccountDefaultAndTheOperatorsServers() throws Exception {
		try (var server = start("ok", null)) {
			var operator = server.operatorConfig(this.dir);
			assertThat(operator).isEqualTo(new AppServerOperatorConfig("b", "low", null, List.of("node_repl")));
		}
		var sent = received();
		assertThat(sent).filteredOn(m -> "config/read".equals(m.path("method").asText()))
			.singleElement()
			.satisfies(m -> assertThat(m.at("/params/cwd").asText()).isEqualTo(this.dir.toString()));
	}

	@Test
	void anAccountWithoutADefaultLeavesTheModelUnset() throws Exception {
		try (var server = start("no-default", null)) {
			assertThat(server.operatorConfig(this.dir))
				.isEqualTo(new AppServerOperatorConfig(null, null, null, List.of()));
		}
	}

	@Test
	void withoutOperatorSettingsKeepsTheAppsOwnSettingsAndDisablesTheOperatorsServers() {
		var spec = AppServerThreadSpec.builder(this.dir)
			.model("mine")
			.config("features", Map.of("other", true))
			.mcpStdioServer("node_repl", "app-repl", List.of(), Map.of())
			.build()
			.withoutOperatorSettings(new AppServerOperatorConfig("b", "low", "flex", List.of("node_repl", "docs")),
					"high");
		assertThat(spec.model()).isEqualTo("mine");
		assertThat(spec.config()).containsEntry("model_reasoning_effort", "high")
			.containsEntry("service_tier", "flex")
			.containsEntry("features", Map.of("other", true, "apps", false, "plugins", false))
			.containsEntry("mcp_servers",
					Map.of("node_repl", Map.of("command", "app-repl"), "docs", Map.of("enabled", false)));
	}

	@Test
	void withoutOperatorSettingsAndNoDefaultsSetsOnlyTheFeatures() {
		var spec = AppServerThreadSpec.builder(this.dir)
			.build()
			.withoutOperatorSettings(new AppServerOperatorConfig(null, null, null, List.of()), null);
		assertThat(spec.model()).isNull();
		assertThat(spec.config()).containsOnlyKeys("features");
	}

	@Test
	void theLaunchedCommandOwnsItsServer() {
		assertThat(CodexAppServer.command("codex")).containsExactly("codex", "--no-daemon", "app-server");
	}

}
