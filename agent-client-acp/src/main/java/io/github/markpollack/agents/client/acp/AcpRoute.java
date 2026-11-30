/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

/**
 * How an ACP connection reaches a CLI. Below the route layer, the caller does not care.
 */
public enum AcpRoute {

	/** Stdio to the CLI itself, for CLIs that speak ACP natively, such as Grok. */
	NATIVE,

	/**
	 * Stdio to the CLI's official ACP adapter process, run with {@code npx}: the Node
	 * {@code @agentclientprotocol/claude-agent-acp} for Claude Code and
	 * {@code @agentclientprotocol/codex-acp} for Codex.
	 */
	OFFICIAL_ADAPTER,

	/**
	 * In the JVM: Agent Client's Java ACP adapter over an in-memory transport. No adapter
	 * process; the CLI is still its own process.
	 */
	JAVA_ADAPTER

}
