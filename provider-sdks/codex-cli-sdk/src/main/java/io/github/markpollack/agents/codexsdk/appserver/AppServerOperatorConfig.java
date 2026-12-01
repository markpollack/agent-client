/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.List;

/**
 * What a thread needs to know to keep the operator's Codex configuration out: the
 * account's default model and its default effort and service tier, from
 * {@code model/list}, and the MCP servers the operator configured, from
 * {@code config/read}. Only names are read from the configuration, never values.
 *
 * @param defaultModel the account's default model, or null if the list names none
 * @param defaultEffort that model's default reasoning effort, or null
 * @param defaultServiceTier that model's default service tier, or null
 * @param mcpServers the names of the MCP servers in the operator's configuration
 * @see AppServerThreadSpec#withoutOperatorSettings(AppServerOperatorConfig, String)
 */
public record AppServerOperatorConfig(String defaultModel, String defaultEffort, String defaultServiceTier,
		List<String> mcpServers) {

	public AppServerOperatorConfig {
		mcpServers = List.copyOf(mcpServers);
	}

}
