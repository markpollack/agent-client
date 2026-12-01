/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every message this client writes is checked against the schema Codex generated at the
 * pinned version: only declared members, every required member, and enum values the
 * schema allows. The methods this client sends and serves must exist in that version.
 */
class AppServerSchemaTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String ROOT = "/codex-app-server-schema/" + AppServerProtocol.PINNED_CODEX_VERSION + "/";

	@Test
	void theMethodsThisClientUsesExistAtThePinnedVersion() throws IOException {
		JsonNode methods = load("methods.json");
		assertThat(names(methods.get("ClientRequest"))).contains(AppServerProtocol.INITIALIZE,
				AppServerProtocol.THREAD_START, AppServerProtocol.THREAD_RESUME, AppServerProtocol.TURN_START,
				AppServerProtocol.TURN_INTERRUPT, AppServerProtocol.MODEL_LIST, AppServerProtocol.CONFIG_READ);
		assertThat(names(methods.get("ClientNotification"))).contains(AppServerProtocol.INITIALIZED);
		assertThat(names(methods.get("ServerRequest"))).contains(AppServerProtocol.COMMAND_APPROVAL,
				AppServerProtocol.FILE_CHANGE_APPROVAL, AppServerProtocol.PERMISSIONS_APPROVAL,
				AppServerProtocol.LEGACY_EXEC_APPROVAL, AppServerProtocol.LEGACY_PATCH_APPROVAL,
				AppServerProtocol.MCP_ELICITATION);
		assertThat(names(methods.get("ServerNotification"))).contains(AppServerProtocol.TURN_COMPLETED,
				AppServerProtocol.ITEM_STARTED, AppServerProtocol.ITEM_COMPLETED, AppServerProtocol.TOKEN_USAGE,
				AppServerProtocol.ERROR);
	}

	@Test
	void initializeConforms() throws IOException {
		conforms("InitializeParams.json", AppServerMessages.initialize("agent-client", "1"));
	}

	@ParameterizedTest
	@EnumSource(SandboxMode.class)
	void threadStartConforms(SandboxMode sandbox) throws IOException {
		for (String policy : List.of("never", "on-request", "untrusted")) {
			var spec = AppServerThreadSpec.builder(Path.of("/work"))
				.model("gpt-5.4-mini")
				.approvalPolicy(policy)
				.sandbox(sandbox)
				.developerInstructions("Answer briefly.")
				.config("mcp_servers", Map.of("docs", Map.of("command", "docs-mcp")))
				.build();
			conforms("ThreadStartParams.json", AppServerMessages.threadStart(spec));
			conforms("ThreadResumeParams.json", AppServerMessages.threadResume("t-1", spec));
		}
	}

	@Test
	void modelListAndConfigReadConform() throws IOException {
		conforms("ModelListParams.json", AppServerMessages.modelList());
		conforms("ConfigReadParams.json", AppServerMessages.configRead(Path.of("/work")));
	}

	@Test
	void aThreadWithoutOperatorSettingsConforms() throws IOException {
		var spec = AppServerThreadSpec.builder(Path.of("/work"))
			.mcpStdioServer("docs", "docs-mcp", List.of(), Map.of())
			.build()
			.withoutOperatorSettings(new AppServerOperatorConfig("gpt-x", "low", "flex", List.of("node_repl")), null);
		conforms("ThreadStartParams.json", AppServerMessages.threadStart(spec));
	}

	@Test
	void turnStartAndInterruptConform() throws IOException {
		conforms("TurnStartParams.json", AppServerMessages.turnStart("t-1", "hello", "low",
				Map.of("type", "object", "properties", Map.of("answer", Map.of("type", "string")))));
		conforms("TurnStartParams.json", AppServerMessages.turnStart("t-1", "hello", null, null));
		conforms("TurnInterruptParams.json", AppServerMessages.turnInterrupt("t-1", "turn-1"));
	}

	@ParameterizedTest
	@EnumSource(AppServerApprovalDecision.class)
	void everyApprovalAnswerConforms(AppServerApprovalDecision decision) throws IOException {
		var permissions = JSON.readTree("{\"cwd\":\"/w\",\"permissions\":{\"network\":{\"enabled\":true}}}");
		var empty = JSON.createObjectNode();
		conforms("CommandExecutionRequestApprovalResponse.json",
				AppServerMessages.approvalResult(request(AppServerProtocol.COMMAND_APPROVAL, empty), decision));
		conforms("FileChangeRequestApprovalResponse.json",
				AppServerMessages.approvalResult(request(AppServerProtocol.FILE_CHANGE_APPROVAL, empty), decision));
		conforms("ExecCommandApprovalResponse.json",
				AppServerMessages.approvalResult(request(AppServerProtocol.LEGACY_EXEC_APPROVAL, empty), decision));
		conforms("ApplyPatchApprovalResponse.json",
				AppServerMessages.approvalResult(request(AppServerProtocol.LEGACY_PATCH_APPROVAL, empty), decision));
		conforms("PermissionsRequestApprovalResponse.json", AppServerMessages
			.approvalResult(request(AppServerProtocol.PERMISSIONS_APPROVAL, permissions), decision));
	}

	@Test
	void aDeclinedPermissionsRequestGrantsNothing() {
		var result = AppServerMessages.approvalResult(
				request(AppServerProtocol.PERMISSIONS_APPROVAL,
						JSON.createObjectNode().set("permissions", JSON.createObjectNode().put("x", 1))),
				AppServerApprovalDecision.DECLINE);
		assertThat(result.get("permissions").isEmpty()).isTrue();
	}

	private static AppServerApprovalRequest request(String method, JsonNode params) {
		return new AppServerApprovalRequest(AppServerApprovalRequest.Kind.COMMAND, method, "t", "u", "i",
				Optional.empty(), Optional.empty(), Optional.empty(), params);
	}

	private static List<String> names(JsonNode array) {
		var names = new ArrayList<String>();
		array.forEach(node -> names.add(node.asText()));
		return names;
	}

	private static JsonNode load(String name) throws IOException {
		try (InputStream in = AppServerSchemaTest.class.getResourceAsStream(ROOT + name)) {
			assertThat(in).as(name).isNotNull();
			return JSON.readTree(in);
		}
	}

	private static void conforms(String schemaName, JsonNode message) throws IOException {
		JsonNode schema = load(schemaName);
		check(schemaName, schema, schema, message);
	}

	/**
	 * A shallow structural check: declared members only, required members present, and a
	 * value that an enum or const allows. Nested objects are checked the same way where
	 * the schema declares their members.
	 */
	private static void check(String path, JsonNode root, JsonNode schema, JsonNode value) {
		schema = resolve(root, schema);
		if (schema.has("anyOf") || schema.has("oneOf") || schema.has("allOf")) {
			JsonNode options = schema.has("anyOf") ? schema.get("anyOf")
					: schema.has("oneOf") ? schema.get("oneOf") : schema.get("allOf");
			var failures = new ArrayList<String>();
			for (JsonNode option : options) {
				try {
					check(path, root, option, value);
					return;
				}
				catch (AssertionError ex) {
					failures.add(ex.getMessage());
				}
			}
			throw new AssertionError(path + " matches no alternative: " + failures);
		}
		if (schema.has("enum")) {
			assertThat(schema.get("enum")).as(path).contains(value);
			return;
		}
		if (schema.has("type") && !typeAllows(schema.get("type"), value))
			throw new AssertionError(path + " has type " + value.getNodeType() + ", schema " + schema.get("type"));
		if (value.isObject() && schema.has("properties")) {
			JsonNode properties = schema.get("properties");
			for (Iterator<String> names = value.fieldNames(); names.hasNext();) {
				String name = names.next();
				if (!properties.has(name)) {
					if (schema.path("additionalProperties").isBoolean()
							&& !schema.get("additionalProperties").asBoolean() || !schema.has("additionalProperties"))
						throw new AssertionError(path + "." + name + " is not declared");
					continue;
				}
				check(path + "." + name, root, properties.get(name), value.get(name));
			}
			schema.path("required")
				.forEach(required -> assertThat(value.has(required.asText())).as(path + " requires " + required)
					.isTrue());
		}
	}

	private static JsonNode resolve(JsonNode root, JsonNode schema) {
		while (schema.has("$ref")) {
			String ref = schema.get("$ref").asText();
			schema = root.at(ref.substring(1));
		}
		return schema;
	}

	private static boolean typeAllows(JsonNode type, JsonNode value) {
		if (type.isArray()) {
			for (JsonNode one : type)
				if (typeAllows(one, value))
					return true;
			return false;
		}
		return switch (type.asText()) {
			case "object" -> value.isObject();
			case "array" -> value.isArray();
			case "string" -> value.isTextual();
			case "integer" -> value.isIntegralNumber();
			case "number" -> value.isNumber();
			case "boolean" -> value.isBoolean();
			case "null" -> value.isNull();
			default -> true;
		};
	}

}
