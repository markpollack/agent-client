/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.nio.file.Path;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The parameters this client writes, in one place so the schema test checks exactly what
 * goes on the wire.
 */
public final class AppServerMessages {

	static final ObjectMapper JSON = new ObjectMapper();

	private AppServerMessages() {
	}

	/** {@code initialize} parameters. */
	public static ObjectNode initialize(String clientName, String clientVersion) {
		ObjectNode params = JSON.createObjectNode();
		params.putObject("clientInfo").put("name", clientName).put("version", clientVersion);
		return params;
	}

	/** {@code thread/start} parameters. */
	public static ObjectNode threadStart(AppServerThreadSpec spec) {
		ObjectNode params = JSON.createObjectNode();
		params.put("cwd", spec.cwd().toString());
		params.put("approvalPolicy", spec.approvalPolicy());
		params.put("sandbox", spec.sandbox().getValue());
		if (spec.model() != null)
			params.put("model", spec.model());
		if (spec.developerInstructions() != null)
			params.put("developerInstructions", spec.developerInstructions());
		if (!spec.config().isEmpty())
			params.set("config", JSON.valueToTree(spec.config()));
		return params;
	}

	/**
	 * {@code thread/resume} parameters: the same settings, applied to an existing thread.
	 */
	public static ObjectNode threadResume(String threadId, AppServerThreadSpec spec) {
		ObjectNode params = threadStart(spec);
		params.put("threadId", threadId);
		return params;
	}

	/** {@code model/list} parameters: the first page, which carries the default. */
	public static ObjectNode modelList() {
		return JSON.createObjectNode();
	}

	/**
	 * {@code config/read} parameters: the effective configuration as seen from a
	 * directory.
	 */
	public static ObjectNode configRead(Path cwd) {
		return JSON.createObjectNode().put("cwd", cwd.toString()).put("includeLayers", false);
	}

	/** {@code turn/start} parameters with one text input. */
	public static ObjectNode turnStart(String threadId, String text, String effort, Map<String, Object> outputSchema) {
		ObjectNode params = JSON.createObjectNode();
		params.put("threadId", threadId);
		ArrayNode input = params.putArray("input");
		input.addObject().put("type", "text").put("text", text);
		if (effort != null)
			params.put("effort", effort);
		if (outputSchema != null && !outputSchema.isEmpty())
			params.set("outputSchema", JSON.valueToTree(outputSchema));
		return params;
	}

	/** {@code turn/interrupt} parameters. */
	public static ObjectNode turnInterrupt(String threadId, String turnId) {
		return JSON.createObjectNode().put("threadId", threadId).put("turnId", turnId);
	}

	/**
	 * The result for a v2 or legacy approval request. A permissions request is granted
	 * exactly what it asked for, or nothing: an empty grant is the only refusal its
	 * response can express.
	 */
	public static ObjectNode approvalResult(AppServerApprovalRequest request, AppServerApprovalDecision decision) {
		ObjectNode result = JSON.createObjectNode();
		switch (request.method()) {
			case AppServerProtocol.LEGACY_EXEC_APPROVAL, AppServerProtocol.LEGACY_PATCH_APPROVAL -> {
				// The legacy refusal is an object that carries its reason.
				if (decision == AppServerApprovalDecision.DECLINE)
					result.putObject("decision").putObject("denied").put("rejection", "Declined by the client");
				else
					result.put("decision", decision.legacyWire());
			}
			case AppServerProtocol.PERMISSIONS_APPROVAL -> {
				if (decision.allows() && request.params().path("permissions").isObject())
					result.set("permissions", request.params().get("permissions").deepCopy());
				else
					result.putObject("permissions");
				result.put("scope", decision == AppServerApprovalDecision.ACCEPT_FOR_SESSION ? "session" : "turn");
			}
			default -> result.put("decision", decision.wire());
		}
		return result;
	}

}
