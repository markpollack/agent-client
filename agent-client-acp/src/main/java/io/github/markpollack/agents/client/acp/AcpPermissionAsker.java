/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.agentclientprotocol.sdk.agent.SyncPromptContext;
import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * Turns a provider's "may I?" into an ACP {@code session/request_permission} to the
 * client of the turn in progress, and waits for its answer. The request names its tool in
 * {@code toolCall.name}. With no turn in progress, nobody can answer, so the action is
 * refused; nothing is ever approved on the client's behalf.
 */
public final class AcpPermissionAsker {

	private static final String ALLOW = "allow";

	private final String sessionId;

	private volatile SyncPromptContext turn;

	public AcpPermissionAsker(String sessionId) {
		this.sessionId = sessionId;
	}

	void bind(SyncPromptContext context) {
		this.turn = context;
	}

	void unbind() {
		this.turn = null;
	}

	/**
	 * Ask the client whether a tool may run.
	 * @param toolName the tool's name, such as {@code Write} or {@code shell}
	 * @param title a short description for a person
	 * @param kind the ACP tool kind
	 * @param rawInput the tool's input as the provider gave it
	 * @return true only if the client chose the allow option
	 */
	public boolean ask(String toolName, String title, AcpSchema.ToolKind kind, Object rawInput) {
		var context = this.turn;
		if (context == null)
			return false;
		var toolCall = new AcpSchema.ToolCallUpdate(UUID.randomUUID().toString(), title, toolName, kind,
				AcpSchema.ToolCallStatus.PENDING, null, null, rawInput, null, null);
		var options = List.of(
				new AcpSchema.PermissionOption(ALLOW, "Allow", AcpSchema.PermissionOptionKind.ALLOW_ONCE, null),
				new AcpSchema.PermissionOption("reject", "Reject", AcpSchema.PermissionOptionKind.REJECT_ONCE, null));
		var answer = context.client()
			.requestPermission(new AcpSchema.RequestPermissionRequest(this.sessionId, toolCall, options,
					Map.of(AcpSessionOptions.META_KEY, Map.of("toolName", toolName))));
		return answer != null && answer.outcome() instanceof AcpSchema.PermissionSelected selected
				&& ALLOW.equals(selected.optionId());
	}

}
