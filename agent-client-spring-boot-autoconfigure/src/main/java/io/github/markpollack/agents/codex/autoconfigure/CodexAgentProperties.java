/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex.autoconfigure;

import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.model.AgentClientMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Configuration properties for Codex Agent Model.
 *
 * @author Spring AI Community
 * @since 0.1.0
 */
@ConfigurationProperties(prefix = "agent-client.codex")
public class CodexAgentProperties {

	/**
	 * Agent client mode controlling default permissiveness. When not set, inherits from
	 * {@code spring.ai.agents.mode} (default: LOOSE). Provider-specific property
	 * overrides (e.g., {@code skip-git-check}) take precedence over mode-derived
	 * defaults.
	 */
	private AgentClientMode mode;

	/**
	 * Model id. Unset by default, so Codex uses its own default for the account: a fixed id
	 * fails where the account cannot use it (for example a mini model on a ChatGPT login).
	 */
	private String model;

	/**
	 * Model reasoning effort ({@code model_reasoning_effort} config override).
	 * Codex-native values: minimal, low, medium, high, xhigh. Null uses the CLI/config
	 * default.
	 */
	private String reasoningEffort;

	/**
	 * Timeout for agent task execution.
	 */
	private Duration timeout = Duration.ofMinutes(5);

	/**
	 * Enable full-auto mode (workspace-write sandbox + never approval).
	 */
	private boolean fullAuto = true;

	/**
	 * Skip git repository check. When not explicitly set, derived from mode: LOOSE
	 * defaults to true (works in any directory), STRICT defaults to false (requires git
	 * repository).
	 */
	private Boolean skipGitCheck;

	/**
	 * Bypass all sandbox restrictions and approval prompts. This is stronger than
	 * full-auto and is disabled unless explicitly configured.
	 */
	private Boolean dangerouslyBypassSandbox;

	/**
	 * Additional directories Codex may write alongside the primary workspace.
	 */
	private List<String> additionalDirectories = List.of();

	/**
	 * Path to the Codex CLI executable. If null, auto-discovery is used.
	 */
	private String executablePath;

	/**
	 * How Codex is reached: {@code exec} (the default) runs {@code codex exec} per call;
	 * {@code app-server} runs {@code codex app-server}, OpenAI's JSON-RPC protocol, and
	 * sends approval requests to an {@code AppServerApprovalHandler} bean when one
	 * exists.
	 */
	private CodexRoute route = CodexRoute.EXEC;

	public String getModel() {
		return model;
	}

	public void setModel(String model) {
		this.model = model;
	}

	public String getReasoningEffort() {
		return reasoningEffort;
	}

	public void setReasoningEffort(String reasoningEffort) {
		this.reasoningEffort = reasoningEffort;
	}

	public Duration getTimeout() {
		return timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

	public boolean isFullAuto() {
		return fullAuto;
	}

	public void setFullAuto(boolean fullAuto) {
		this.fullAuto = fullAuto;
	}

	public AgentClientMode getMode() {
		return mode;
	}

	public void setMode(AgentClientMode mode) {
		this.mode = mode;
	}

	/**
	 * Returns whether to skip the git repository check. If explicitly set via
	 * {@code spring.ai.agents.codex.skip-git-check}, that value wins. Otherwise, derived
	 * from mode: LOOSE -> true, STRICT -> false, unset -> true (LOOSE is the default
	 * mode).
	 */
	public boolean isSkipGitCheck() {
		if (this.skipGitCheck != null) {
			return this.skipGitCheck;
		}
		if (this.mode == AgentClientMode.STRICT) {
			return false;
		}
		// Default: LOOSE behavior — skip git check for frictionless operation
		return true;
	}

	public void setSkipGitCheck(Boolean skipGitCheck) {
		this.skipGitCheck = skipGitCheck;
	}

	/**
	 * Returns whether to bypass all sandbox and approval restrictions. This stronger
	 * level is never inferred from the portable mode; LOOSE uses full-auto
	 * (workspace-write plus never approval). It must be enabled explicitly.
	 */
	public boolean isDangerouslyBypassSandbox() {
		if (this.dangerouslyBypassSandbox != null) {
			return this.dangerouslyBypassSandbox;
		}
		return false;
	}

	public void setDangerouslyBypassSandbox(Boolean dangerouslyBypassSandbox) {
		this.dangerouslyBypassSandbox = dangerouslyBypassSandbox;
	}

	public List<String> getAdditionalDirectories() {
		return additionalDirectories;
	}

	public void setAdditionalDirectories(List<String> additionalDirectories) {
		this.additionalDirectories = additionalDirectories != null ? List.copyOf(additionalDirectories) : List.of();
	}

	public String getExecutablePath() {
		return executablePath;
	}

	public void setExecutablePath(String executablePath) {
		this.executablePath = executablePath;
	}

	public CodexRoute getRoute() {
		return route;
	}

	public void setRoute(CodexRoute route) {
		this.route = route != null ? route : CodexRoute.EXEC;
	}

}
