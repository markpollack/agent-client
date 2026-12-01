/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.agentclientprotocol.sdk.agent.SyncPromptContext;
import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * Turns a provider's "may I?" into an ACP {@code session/request_permission} to the
 * client of the turn in progress, and waits for its answer. The request names its tool in
 * {@code toolCall.name} and carries the turn's caller in its {@code _meta}: the caller
 * the prompt named, else the one the session was started for. With no turn in progress,
 * nobody can answer, so the action is refused; nothing is ever approved on the client's
 * behalf.
 */
public final class AcpPermissionAsker {

	private static final String ALLOW = "allow";

	private final String sessionId;

	private volatile Turn turn;

	public AcpPermissionAsker(String sessionId) {
		this.sessionId = sessionId;
	}

	/** The client's answer to one permission request, and who gave it. */
	public record Answer(boolean allowed, Optional<AcpCaller> answeredBy) {
	}

	private record Turn(SyncPromptContext context, AcpCaller caller) {
	}

	void bind(SyncPromptContext context, AcpCaller caller) {
		this.turn = new Turn(context, caller);
	}

	void unbind() {
		this.turn = null;
	}

	/** Whom the turn in progress is for, if it names anyone. */
	public Optional<AcpCaller> caller() {
		var current = this.turn;
		return current == null ? Optional.empty() : Optional.ofNullable(current.caller());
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
		return answer(toolName, title, kind, rawInput).allowed();
	}

	/**
	 * Ask the client whether a tool may run, and learn who answered: the caller in the
	 * answer's {@code _meta}, which a client that knows its signed-in user adds.
	 * @param toolName the tool's name, such as {@code Write} or {@code shell}
	 * @param title a short description for a person
	 * @param kind the ACP tool kind
	 * @param rawInput the tool's input as the provider gave it
	 * @return the answer; not allowed when no turn is in progress
	 */
	public Answer answer(String toolName, String title, AcpSchema.ToolKind kind, Object rawInput) {
		return answer(toolName, title, kind, rawInput, null, null);
	}

	/**
	 * Ask the client whether a tool may run, showing what it is about to do.
	 * @param toolName the tool's name, such as {@code Write} or {@code apply_patch}
	 * @param title a short description for a person
	 * @param kind the ACP tool kind
	 * @param rawInput the tool's input, as plain maps, lists and strings
	 * @param content what the tool is about to produce, such as an ACP diff per file, or
	 * null
	 * @param locations the files the tool touches, or null
	 * @return the answer; not allowed when no turn is in progress
	 */
	public Answer answer(String toolName, String title, AcpSchema.ToolKind kind, Object rawInput,
			List<AcpSchema.ToolCallContent> content, List<AcpSchema.ToolCallLocation> locations) {
		var current = this.turn;
		if (current == null)
			return new Answer(false, Optional.empty());
		var toolCall = new AcpSchema.ToolCallUpdate(UUID.randomUUID().toString(), title, toolName, kind,
				AcpSchema.ToolCallStatus.PENDING, content, locations, rawInput, null, null);
		var options = List.of(
				new AcpSchema.PermissionOption(ALLOW, "Allow", AcpSchema.PermissionOptionKind.ALLOW_ONCE, null),
				new AcpSchema.PermissionOption("reject", "Reject", AcpSchema.PermissionOptionKind.REJECT_ONCE, null));
		var response = current.context()
			.client()
			.requestPermission(
					new AcpSchema.RequestPermissionRequest(this.sessionId, toolCall, options, meta(current, toolName)));
		boolean allowed = response != null && response.outcome() instanceof AcpSchema.PermissionSelected selected
				&& ALLOW.equals(selected.optionId());
		return new Answer(allowed, response == null ? Optional.empty() : AcpCaller.fromMeta(response.meta()));
	}

	/**
	 * The request's {@code _meta}. The SDK adds the prompt's own caller; only the
	 * session's caller, for a prompt that named none, is added here.
	 */
	private static Map<String, Object> meta(Turn turn, String toolName) {
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put(AcpSessionOptions.META_KEY, Map.of("toolName", toolName));
		if (turn.context().getCaller() == null && turn.caller() != null)
			return turn.caller().addToMeta(meta);
		return meta;
	}

}
