/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Codex asks before acting. The typed fields are the ones a person needs to decide;
 * {@code params} keeps the whole request as Codex sent it.
 *
 * <p>
 * A file-change request names what is about to be written in {@code changes}. The v2
 * {@code item/fileChange/requestApproval} carries only the item id, so the changes come
 * from the {@code fileChange} item the turn announced with that id; a legacy
 * {@code applyPatchApproval} carries them itself.
 *
 * @param kind what is being asked for
 * @param method the protocol method that carried the request
 * @param threadId the thread
 * @param turnId the turn
 * @param itemId the item the approval is for
 * @param command the command, for a command approval
 * @param cwd the command's working directory, when given
 * @param reason Codex's stated reason, when given
 * @param params the request's original parameters
 * @param changes the files a file-change request is about to write; empty otherwise, or
 * when Codex did not say
 */
public record AppServerApprovalRequest(Kind kind, String method, String threadId, String turnId, String itemId,
		Optional<String> command, Optional<String> cwd, Optional<String> reason, JsonNode params,
		List<AppServerFileChange> changes) {

	private static final TypeReference<LinkedHashMap<String, Object>> PLAIN = new TypeReference<>() {
	};

	private static final ObjectMapper JSON = new ObjectMapper();

	public AppServerApprovalRequest {
		changes = changes == null ? List.of() : List.copyOf(changes);
	}

	/**
	 * A request without file changes.
	 * @param kind what is being asked for
	 * @param method the protocol method that carried the request
	 * @param threadId the thread
	 * @param turnId the turn
	 * @param itemId the item the approval is for
	 * @param command the command, for a command approval
	 * @param cwd the command's working directory, when given
	 * @param reason Codex's stated reason, when given
	 * @param params the request's original parameters
	 */
	public AppServerApprovalRequest(Kind kind, String method, String threadId, String turnId, String itemId,
			Optional<String> command, Optional<String> cwd, Optional<String> reason, JsonNode params) {
		this(kind, method, threadId, turnId, itemId, command, cwd, reason, params, List.of());
	}

	/** What an approval request asks for. */
	public enum Kind {

		/** Run a shell command. */
		COMMAND,

		/** Apply a file change. */
		FILE_CHANGE,

		/** Grant additional permissions. */
		PERMISSIONS

	}

	/**
	 * The tool-like name of the action: {@code shell}, {@code apply_patch} or
	 * {@code permissions}.
	 */
	public String toolName() {
		return switch (this.kind) {
			case COMMAND -> "shell";
			case FILE_CHANGE -> "apply_patch";
			case PERMISSIONS -> "permissions";
		};
	}

	/**
	 * This request with the changes it is about to write.
	 * @param fileChanges the changes
	 * @return a copy carrying them
	 */
	public AppServerApprovalRequest withChanges(List<AppServerFileChange> fileChanges) {
		return new AppServerApprovalRequest(this.kind, this.method, this.threadId, this.turnId, this.itemId,
				this.command, this.cwd, this.reason, this.params, fileChanges);
	}

	/**
	 * The request's parameters as plain Java values: maps, lists, strings, numbers,
	 * booleans and nulls, with no JSON library types, so any mapper can write them again.
	 * @return a new mutable map; empty when there are no parameters
	 */
	public Map<String, Object> plainParams() {
		if (this.params == null || !this.params.isObject())
			return new LinkedHashMap<>();
		return JSON.convertValue(this.params, PLAIN);
	}

}
