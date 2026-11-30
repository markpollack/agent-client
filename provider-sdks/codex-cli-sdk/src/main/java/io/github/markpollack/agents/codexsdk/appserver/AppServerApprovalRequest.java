/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Codex asks before acting. The typed fields are the ones a person needs to decide;
 * {@code params} keeps the whole request as Codex sent it.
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
 */
public record AppServerApprovalRequest(Kind kind, String method, String threadId, String turnId, String itemId,
		Optional<String> command, Optional<String> cwd, Optional<String> reason, JsonNode params) {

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

}
