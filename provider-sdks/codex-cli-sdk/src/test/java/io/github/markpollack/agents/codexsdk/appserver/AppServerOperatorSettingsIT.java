/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Live, on the installed Codex and its existing login (no API key): what a thread gets
 * from the operator's configuration, and what
 * {@link AppServerThreadSpec#withoutOperatorSettings} keeps out. The thread reports its
 * model, effort and instruction sources; {@code mcpServerStatus/list} reports each MCP
 * server's state for the thread. Only names and states are asserted or printed, never
 * configuration values.
 */
class AppServerOperatorSettingsIT {

	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	@TempDir
	Path workspace;

	@BeforeAll
	static void codexIsSignedIn() throws Exception {
		Process status;
		try {
			status = new ProcessBuilder("codex", "login", "status").redirectErrorStream(true).start();
		}
		catch (java.io.IOException ex) {
			status = null;
		}
		assumeTrue(status != null, "Codex CLI is not installed");
		String out = new String(status.getInputStream().readAllBytes());
		status.waitFor(30, TimeUnit.SECONDS);
		assumeTrue(out.contains("Logged in"), "Codex is not signed in");
	}

	private JsonNode start(CodexAppServer server, AppServerThreadSpec spec) {
		return server.request(AppServerProtocol.THREAD_START, AppServerMessages.threadStart(spec), TIMEOUT);
	}

	private static List<String> servers(CodexAppServer server, JsonNode thread, String state) {
		var params = AppServerMessages.JSON.createObjectNode().put("threadId", thread.at("/thread/id").asText());
		var names = new ArrayList<String>();
		server.request("mcpServerStatus/list", params, TIMEOUT).path("data").forEach(entry -> {
			if (state == null || state.equals(entry.path("runtimeStatus").asText()))
				names.add(entry.path("name").asText());
		});
		return names;
	}

	@Test
	void theOperatorsSettingsApplyByDefaultAndAreKeptOutOnRequest() throws Exception {
		try (var server = CodexAppServer.start("codex", this.workspace, Map.of(), null)) {
			var operator = server.operatorConfig(this.workspace);
			var base = AppServerThreadSpec.builder(this.workspace).sandbox(SandboxMode.READ_ONLY).build();
			JsonNode config = server.request(AppServerProtocol.CONFIG_READ,
					AppServerMessages.configRead(this.workspace), TIMEOUT);
			String operatorModel = config.at("/config/model").asText(null);
			String operatorEffort = config.at("/config/model_reasoning_effort").asText(null);

			JsonNode applied = start(server, base);
			JsonNode kept = start(server, base.withoutOperatorSettings(operator, null));

			System.out.printf("operator: model=%s effort=%s servers=%s%n", operatorModel, operatorEffort,
					operator.mcpServers());
			System.out.printf("account default: %s%n", operator);
			System.out.printf("applied: model=%s effort=%s servers=%s instructions=%s%n",
					applied.path("model").asText(), applied.path("reasoningEffort").asText(),
					servers(server, applied, null), applied.path("instructionSources"));
			System.out.printf("kept out: model=%s effort=%s servers=%s disabled=%s instructions=%s%n",
					kept.path("model").asText(), kept.path("reasoningEffort").asText(), servers(server, kept, null),
					servers(server, kept, "disabled"), kept.path("instructionSources"));

			if (operatorModel != null)
				assertThat(applied.path("model").asText()).isEqualTo(operatorModel);
			if (operator.defaultModel() != null)
				assertThat(kept.path("model").asText()).isEqualTo(operator.defaultModel());
			if (operator.defaultEffort() != null)
				assertThat(kept.path("reasoningEffort").asText()).isEqualTo(operator.defaultEffort());
			var keptServers = servers(server, kept, null);
			assertThat(keptServers).as("only the operator's own servers remain, each disabled")
				.containsExactlyInAnyOrderElementsOf(operator.mcpServers());
			assertThat(servers(server, kept, "disabled")).containsExactlyInAnyOrderElementsOf(operator.mcpServers());

			String thread = kept.at("/thread/id").asText();
			var result = server.runTurn(thread, "Reply with the single word PONG and nothing else.", null, null, null,
					Duration.ofMinutes(3));
			assertThat(result.completed()).as("the turn completes on the existing login").isTrue();
			assertThat(result.finalText()).contains("PONG");
		}
	}

}
