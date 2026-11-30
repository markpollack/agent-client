/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.claude;

import io.github.markpollack.claude.agent.sdk.mcp.McpServerConfig;
import io.github.markpollack.agents.model.AgentOptions;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration options for Claude Code Agent Model implementations.
 *
 * @author Mark Pollack
 * @since 1.1.0
 */
public class ClaudeAgentOptions implements AgentOptions {

	/**
	 * The model name to use (e.g., "claude-sonnet-4-20250514" or "sonnet").
	 */
	private String model;

	/**
	 * Timeout for agent execution.
	 */
	private Duration timeout = Duration.ofMinutes(10);

	/**
	 * Working directory for agent execution. If null, uses system temp directory.
	 */
	private String workingDirectory;

	/**
	 * Environment variables to set for the agent process.
	 */
	private Map<String, String> environmentVariables = Map.of();

	/**
	 * Extra provider-specific options for forward compatibility.
	 */
	private Map<String, Object> extras = Map.of();

	/**
	 * Path to the Claude CLI executable. If null, uses default discovery.
	 */
	private String executablePath;

	/**
	 * YOLO mode - "You Only Live Once" mode that bypasses ALL permission checks. When
	 * true, the agent will execute all operations without any safety prompts including
	 * file modifications, command execution, and potentially destructive operations. USE
	 * WITH EXTREME CAUTION - This is the most dangerous permission mode.
	 */
	private boolean yolo = true;

	/**
	 * System prompt configuration. Can be either a simple string or a preset
	 * configuration. Default is null (no system prompt).
	 */
	private SystemPrompt systemPrompt;

	/**
	 * Setting sources to load (user, project, local). Unset, the CLI loads its own
	 * default, which includes the user's settings and the workspace's {@code CLAUDE.md}.
	 * Once set, exactly these load, and an empty list loads none.
	 */
	private List<SettingSource> settingSources = List.of();

	private boolean settingSourcesSet;

	/**
	 * Programmatic subagent definitions. Allows defining agents inline without filesystem
	 * dependencies.
	 */
	private Map<String, AgentDefinition> agents = Map.of();

	/**
	 * When true, resumed sessions will fork to a new session ID rather than continuing
	 * the previous session.
	 */
	private boolean forkSession = false;

	/**
	 * Include partial message events for real-time UI streaming.
	 */
	private boolean includePartialMessages = false;

	/**
	 * Reasoning effort level for the session. Maps to the {@code --effort} CLI flag.
	 * Claude-native values: {@code low}, {@code medium}, {@code high}, {@code xhigh},
	 * {@code max} (a wider range than the portable {@code AgentOptions#getEffort()}
	 * values). Null uses the CLI default.
	 */
	private String effort;

	/**
	 * Maximum thinking tokens for extended thinking mode.
	 */
	private Integer maxThinkingTokens;

	/**
	 * Maximum tokens for the response.
	 */
	private Integer maxTokens;

	/**
	 * Available built-in tools. Null retains CLI defaults; an empty list disables all
	 * built-in tools. This is independent of tool approval rules and MCP tools.
	 */
	private List<String> tools;

	/**
	 * Tool approval rules: matching tools may run without prompting. This does not
	 * restrict which tools are available; use tools for built-in tool selection.
	 */
	private List<String> allowedTools = List.of();

	/**
	 * List of tools that are not allowed to be used.
	 */
	private List<String> disallowedTools = List.of();

	/**
	 * JSON schema for structured output.
	 */
	private Map<String, Object> jsonSchema;

	/**
	 * MCP server configurations.
	 */
	private Map<String, McpServerConfig> mcpServers = new HashMap<>();

	/**
	 * Maximum number of agentic turns before stopping.
	 */
	private Integer maxTurns;

	/**
	 * Maximum budget in USD before stopping.
	 */
	private Double maxBudgetUsd;

	/**
	 * Fallback model to use if the primary model is unavailable.
	 */
	private String fallbackModel;

	/**
	 * Additional text to append to the default system prompt.
	 */
	private String appendSystemPrompt;

	public ClaudeAgentOptions() {
	}

	public ClaudeAgentOptions(String model) {
		this.model = model;
	}

	@Override
	public String getModel() {
		return model;
	}

	public void setModel(String model) {
		this.model = model;
	}

	@Override
	public Duration getTimeout() {
		return timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

	@Override
	public String getWorkingDirectory() {
		return workingDirectory;
	}

	public void setWorkingDirectory(String workingDirectory) {
		this.workingDirectory = workingDirectory;
	}

	@Override
	public Map<String, String> getEnvironmentVariables() {
		return environmentVariables;
	}

	public void setEnvironmentVariables(Map<String, String> environmentVariables) {
		this.environmentVariables = environmentVariables != null ? environmentVariables : Map.of();
	}

	public String getExecutablePath() {
		return executablePath;
	}

	public void setExecutablePath(String executablePath) {
		this.executablePath = executablePath;
	}

	public boolean isYolo() {
		return yolo;
	}

	public void setYolo(boolean yolo) {
		this.yolo = yolo;
	}

	public SystemPrompt getSystemPrompt() {
		return systemPrompt;
	}

	public void setSystemPrompt(SystemPrompt systemPrompt) {
		this.systemPrompt = systemPrompt;
	}

	public List<SettingSource> getSettingSources() {
		return settingSources;
	}

	public void setSettingSources(List<SettingSource> settingSources) {
		this.settingSources = settingSources != null ? settingSources : List.of();
		this.settingSourcesSet = settingSources != null;
	}

	/**
	 * Whether setting sources were set. Only then are they passed to the CLI, so an empty
	 * list loads no settings and an unset one keeps the CLI's default.
	 * @return true when set
	 */
	public boolean isSettingSourcesSet() {
		return settingSourcesSet;
	}

	public Map<String, AgentDefinition> getAgents() {
		return agents;
	}

	public void setAgents(Map<String, AgentDefinition> agents) {
		this.agents = agents != null ? agents : Map.of();
	}

	public boolean isForkSession() {
		return forkSession;
	}

	public void setForkSession(boolean forkSession) {
		this.forkSession = forkSession;
	}

	public boolean isIncludePartialMessages() {
		return includePartialMessages;
	}

	public void setIncludePartialMessages(boolean includePartialMessages) {
		this.includePartialMessages = includePartialMessages;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p>
	 * Claude-native override: accepts the full CLI range ({@code low}, {@code medium},
	 * {@code high}, {@code xhigh}, {@code max}), a superset of the portable values.
	 */
	@Override
	public String getEffort() {
		return effort;
	}

	public void setEffort(String effort) {
		this.effort = effort;
	}

	public Integer getMaxThinkingTokens() {
		return maxThinkingTokens;
	}

	public void setMaxThinkingTokens(Integer maxThinkingTokens) {
		this.maxThinkingTokens = maxThinkingTokens;
	}

	public Integer getMaxTokens() {
		return maxTokens;
	}

	public void setMaxTokens(Integer maxTokens) {
		this.maxTokens = maxTokens;
	}

	public List<String> getTools() {
		return tools;
	}

	public void setTools(List<String> tools) {
		this.tools = tools != null ? List.copyOf(tools) : null;
	}

	public List<String> getAllowedTools() {
		return allowedTools;
	}

	public void setAllowedTools(List<String> allowedTools) {
		this.allowedTools = allowedTools != null ? allowedTools : List.of();
	}

	public List<String> getDisallowedTools() {
		return disallowedTools;
	}

	public void setDisallowedTools(List<String> disallowedTools) {
		this.disallowedTools = disallowedTools != null ? disallowedTools : List.of();
	}

	@Override
	public Map<String, Object> getJsonSchema() {
		return jsonSchema;
	}

	public void setJsonSchema(Map<String, Object> jsonSchema) {
		this.jsonSchema = jsonSchema;
	}

	public Map<String, McpServerConfig> getMcpServers() {
		return mcpServers;
	}

	public void setMcpServers(Map<String, McpServerConfig> mcpServers) {
		this.mcpServers = mcpServers != null ? mcpServers : new HashMap<>();
	}

	@Override
	public Integer getMaxTurns() {
		return maxTurns;
	}

	public void setMaxTurns(Integer maxTurns) {
		this.maxTurns = maxTurns;
	}

	public Double getMaxBudgetUsd() {
		return maxBudgetUsd;
	}

	public void setMaxBudgetUsd(Double maxBudgetUsd) {
		this.maxBudgetUsd = maxBudgetUsd;
	}

	public String getFallbackModel() {
		return fallbackModel;
	}

	public void setFallbackModel(String fallbackModel) {
		this.fallbackModel = fallbackModel;
	}

	public String getAppendSystemPrompt() {
		return appendSystemPrompt;
	}

	public void setAppendSystemPrompt(String appendSystemPrompt) {
		this.appendSystemPrompt = appendSystemPrompt;
	}

	@Override
	public Map<String, Object> getExtras() {
		return extras;
	}

	public void setExtras(Map<String, Object> extras) {
		this.extras = extras != null ? extras : Map.of();
	}

	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Builder for ClaudeAgentOptions.
	 */
	public static final class Builder {

		private final ClaudeAgentOptions options = new ClaudeAgentOptions();

		private Builder() {
		}

		public Builder model(String model) {
			options.setModel(model);
			return this;
		}

		public Builder timeout(Duration timeout) {
			options.setTimeout(timeout);
			return this;
		}

		public Builder workingDirectory(String workingDirectory) {
			options.setWorkingDirectory(workingDirectory);
			return this;
		}

		public Builder environmentVariables(Map<String, String> environmentVariables) {
			options.setEnvironmentVariables(environmentVariables);
			return this;
		}

		public Builder executablePath(String executablePath) {
			options.setExecutablePath(executablePath);
			return this;
		}

		public Builder yolo(boolean yolo) {
			options.setYolo(yolo);
			return this;
		}

		public Builder systemPrompt(SystemPrompt systemPrompt) {
			options.setSystemPrompt(systemPrompt);
			return this;
		}

		public Builder systemPrompt(String prompt) {
			options.setSystemPrompt(SystemPrompt.of(prompt));
			return this;
		}

		public Builder settingSources(List<SettingSource> settingSources) {
			options.setSettingSources(settingSources);
			return this;
		}

		public Builder settingSources(SettingSource... settingSources) {
			options.setSettingSources(List.of(settingSources));
			return this;
		}

		public Builder agents(Map<String, AgentDefinition> agents) {
			options.setAgents(agents);
			return this;
		}

		public Builder forkSession(boolean forkSession) {
			options.setForkSession(forkSession);
			return this;
		}

		public Builder includePartialMessages(boolean includePartialMessages) {
			options.setIncludePartialMessages(includePartialMessages);
			return this;
		}

		public Builder extras(Map<String, Object> extras) {
			options.setExtras(extras);
			return this;
		}

		/**
		 * Sets the reasoning effort level ({@code --effort}). Claude-native values:
		 * {@code low}, {@code medium}, {@code high}, {@code xhigh}, {@code max}.
		 */
		public Builder effort(String effort) {
			options.setEffort(effort);
			return this;
		}

		public Builder maxThinkingTokens(Integer maxThinkingTokens) {
			options.setMaxThinkingTokens(maxThinkingTokens);
			return this;
		}

		public Builder maxTokens(Integer maxTokens) {
			options.setMaxTokens(maxTokens);
			return this;
		}

		/**
		 * Selects available built-in tools, separately from approval rules.
		 * @param tools null for CLI defaults, empty for none, or explicit tool names
		 * @return this builder
		 */
		public Builder tools(List<String> tools) {
			options.setTools(tools);
			return this;
		}

		public Builder allowedTools(List<String> allowedTools) {
			options.setAllowedTools(allowedTools);
			return this;
		}

		public Builder disallowedTools(List<String> disallowedTools) {
			options.setDisallowedTools(disallowedTools);
			return this;
		}

		public Builder jsonSchema(Map<String, Object> jsonSchema) {
			options.setJsonSchema(jsonSchema);
			return this;
		}

		public Builder mcpServers(Map<String, McpServerConfig> mcpServers) {
			options.setMcpServers(mcpServers);
			return this;
		}

		public Builder maxTurns(Integer maxTurns) {
			options.setMaxTurns(maxTurns);
			return this;
		}

		public Builder maxBudgetUsd(Double maxBudgetUsd) {
			options.setMaxBudgetUsd(maxBudgetUsd);
			return this;
		}

		public Builder fallbackModel(String fallbackModel) {
			options.setFallbackModel(fallbackModel);
			return this;
		}

		public Builder appendSystemPrompt(String appendSystemPrompt) {
			options.setAppendSystemPrompt(appendSystemPrompt);
			return this;
		}

		public ClaudeAgentOptions build() {
			return options;
		}

	}

}