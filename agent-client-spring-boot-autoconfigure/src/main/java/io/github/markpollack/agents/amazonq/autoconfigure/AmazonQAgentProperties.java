/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.amazonq.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Configuration properties for Amazon Q Agent.
 *
 * @author Spring AI Community
 * @since 0.1.0
 */
@ConfigurationProperties(prefix = "agent-client.amazon-q")
public class AmazonQAgentProperties {

	/**
	 * The model to use for Amazon Q.
	 */
	/**
	 * Model id. Unset by default, so the CLI uses the model it is configured with; a fixed
	 * id stops working when the CLI's catalogue or the account's provider changes.
	 */
	private String model;

	/**
	 * Execution timeout.
	 */
	private Duration timeout = Duration.ofMinutes(10);

	/**
	 * Whether to trust all tools for autonomous execution.
	 */
	private boolean trustAllTools = true;

	/**
	 * Specific tools to trust (overrides trustAllTools if set).
	 */
	private List<String> trustTools = new ArrayList<>();

	/**
	 * Agent/context profile to use.
	 */
	private String agent;

	/**
	 * Enable verbose logging.
	 */
	private boolean verbose = false;

	/**
	 * Path to Amazon Q CLI executable (optional, auto-discovered if not set).
	 */
	private String executablePath;

	public String getModel() {
		return model;
	}

	public void setModel(String model) {
		this.model = model;
	}

	public Duration getTimeout() {
		return timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

	public boolean isTrustAllTools() {
		return trustAllTools;
	}

	public void setTrustAllTools(boolean trustAllTools) {
		this.trustAllTools = trustAllTools;
	}

	public List<String> getTrustTools() {
		return trustTools;
	}

	public void setTrustTools(List<String> trustTools) {
		this.trustTools = trustTools;
	}

	public String getAgent() {
		return agent;
	}

	public void setAgent(String agent) {
		this.agent = agent;
	}

	public boolean isVerbose() {
		return verbose;
	}

	public void setVerbose(boolean verbose) {
		this.verbose = verbose;
	}

	public String getExecutablePath() {
		return executablePath;
	}

	public void setExecutablePath(String executablePath) {
		this.executablePath = executablePath;
	}

}
