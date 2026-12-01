/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

/**
 * Agent Client's Codex settings for the Java adapter route, bound in every framework from
 * {@code agent-client.codex.model}, {@code reasoning-effort} and {@code executable-path},
 * the property names the synchronous Codex provider uses. An unset value leaves the
 * choice to Codex: the account's default, or the operator's configuration when it
 * applies.
 *
 * @param model the model, or null
 * @param reasoningEffort the reasoning effort, or null
 * @param executable the Codex executable, or null for {@code codex} on the PATH
 */
public record CodexSettings(String model, String reasoningEffort, String executable) {

	/** Nothing set: Codex chooses. */
	public static CodexSettings defaults() {
		return new CodexSettings(null, null, null);
	}

}
