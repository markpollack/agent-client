/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Answers the app server's requests to this client: approvals go to the handler, MCP
 * elicitations are declined, and anything else gets a JSON-RPC error so the turn does not
 * stall.
 */
final class AppServerApprovals {

	private static final Logger logger = LoggerFactory.getLogger(AppServerApprovals.class);

	private AppServerApprovals() {
	}

	/** The thread an approval request names, when the request is an approval. */
	static Optional<String> threadOf(String method, JsonNode params) {
		return request(method, params).map(AppServerApprovalRequest::threadId).filter(id -> !id.isEmpty());
	}

	/** The complete reply to one server request. */
	static ObjectNode reply(JsonNode id, String method, JsonNode params, AppServerApprovalHandler handler) {
		return reply(id, method, params, handler, UnaryOperator.identity());
	}

	/**
	 * The complete reply to one server request, with the approval request completed by
	 * what the turn already knows (for a v2 file change, the changes of its item) before
	 * the handler sees it.
	 */
	static ObjectNode reply(JsonNode id, String method, JsonNode params, AppServerApprovalHandler handler,
			UnaryOperator<AppServerApprovalRequest> complete) {
		ObjectNode reply = AppServerMessages.JSON.createObjectNode();
		reply.set("id", id);
		var request = request(method, params).map(complete);
		if (request.isPresent())
			reply.set("result", AppServerMessages.approvalResult(request.get(), decide(handler, request.get())));
		else if (AppServerProtocol.MCP_ELICITATION.equals(method))
			reply.putObject("result").put("action", "decline");
		else
			reply.putObject("error")
				.put("code", -32601)
				.put("message", "Agent Client does not serve " + method + " on the app-server route");
		return reply;
	}

	private static AppServerApprovalDecision decide(AppServerApprovalHandler handler,
			AppServerApprovalRequest request) {
		try {
			var decision = handler.decide(request);
			return decision == null ? AppServerApprovalDecision.DECLINE : decision;
		}
		catch (RuntimeException ex) {
			logger.warn("Approval handler failed for {}; declining: {}", request.method(), ex.getMessage());
			return AppServerApprovalDecision.DECLINE;
		}
	}

	static Optional<AppServerApprovalRequest> request(String method, JsonNode params) {
		AppServerApprovalRequest.Kind kind = switch (method) {
			case AppServerProtocol.COMMAND_APPROVAL, AppServerProtocol.LEGACY_EXEC_APPROVAL ->
				AppServerApprovalRequest.Kind.COMMAND;
			case AppServerProtocol.FILE_CHANGE_APPROVAL, AppServerProtocol.LEGACY_PATCH_APPROVAL ->
				AppServerApprovalRequest.Kind.FILE_CHANGE;
			case AppServerProtocol.PERMISSIONS_APPROVAL -> AppServerApprovalRequest.Kind.PERMISSIONS;
			default -> null;
		};
		if (kind == null)
			return Optional.empty();
		JsonNode command = params.path("command");
		Optional<String> commandText = command.isArray()
				? Optional.of(String.join(" ", AppServerMessages.JSON.convertValue(command, String[].class)))
				: text(params, "command");
		String threadId = text(params, "threadId").or(() -> text(params, "conversationId")).orElse("");
		String itemId = text(params, "itemId").or(() -> text(params, "callId")).orElse("");
		var changes = AppServerProtocol.LEGACY_PATCH_APPROVAL.equals(method) ? AppServerFileChange.fromLegacy(params)
				: List.<AppServerFileChange>of();
		return Optional.of(new AppServerApprovalRequest(kind, method, threadId, text(params, "turnId").orElse(""),
				itemId, commandText, text(params, "cwd"), text(params, "reason"), params, changes));
	}

	static Optional<String> text(JsonNode node, String field) {
		JsonNode value = node.path(field);
		return value.isTextual() ? Optional.of(value.asText()) : Optional.empty();
	}

}
