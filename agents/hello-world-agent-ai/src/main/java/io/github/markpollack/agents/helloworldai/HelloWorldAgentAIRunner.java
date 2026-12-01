/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.helloworldai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.markpollack.agents.client.AgentClient;
import io.github.markpollack.agents.client.AgentClientResponse;
import io.github.markpollack.agents.claude.ClaudeAgentModel;
import io.github.markpollack.agents.claude.ClaudeAgentOptions;
import io.github.markpollack.claude.agent.sdk.config.ClaudeCliDiscovery;
import io.github.markpollack.agents.core.AgentRunner;
import io.github.markpollack.agents.core.LauncherSpec;
import io.github.markpollack.agents.core.Result;
import io.github.markpollack.agents.core.SetupContext;
import io.github.markpollack.agents.model.AgentApi;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Hello World AI Agent implementation that uses the AgentClient to invoke real AI agents
 * for file creation. This demonstrates the integration between spring-ai-agents
 * components and showcases actual AI-powered code generation.
 *
 * @author Mark Pollack
 * @since 1.1.0
 */
public class HelloWorldAgentAIRunner implements AgentRunner {

	private static final Logger log = LoggerFactory.getLogger(HelloWorldAgentAIRunner.class);

	private static final String DEFAULT_GOAL = "Create a hello.txt file with creative content about the power of AI agents in software development. Make the content inspiring and informative.";

	@Override
	public Result run(SetupContext setup, LauncherSpec spec) {
		log.info("Executing hello-world-agent-ai");
		try {
			// Parse and validate inputs
			Map<String, Object> inputs = spec.inputs();
			String path = (String) inputs.get("path");
			String content = (String) inputs.get("content");
			String provider = (String) inputs.get("provider");

			// Apply defaults
			if (provider == null || provider.isBlank()) {
				provider = "claude";
			}
			if (content == null || content.isBlank()) {
				content = "Hello World!";
			}

			log.info("Hello-world-agent-ai inputs: path={}, content={}, provider={}", path, content, provider);

			// Validate required inputs
			if (path == null || path.isBlank()) {
				return Result.fail("Missing required input: path");
			}

			// Create AI agent based on provider
			AgentApi agentModel = createAgentModel(provider, spec.cwd());
			if (agentModel == null) {
				return Result.fail("Failed to create agent model for provider: " + provider);
			}

			// Check if agent is available
			if (!agentModel.isAvailable()) {
				return Result.fail("Agent model is not available for provider: " + provider
						+ ". Please check API keys and CLI tools installation.");
			}

			// Construct AI goal from user inputs
			String goal = String.format("Create a file at path '%s' with content: %s", path, content);

			// Create AgentClient and execute the goal
			AgentClient client = AgentClient.create(agentModel);
			log.info("Executing AI agent goal for file: {}", path);

			AgentClientResponse response = client.goal(goal).workingDirectory(spec.cwd()).run();

			// Verify response
			if (response == null) {
				return Result.fail("Agent returned null response");
			}

			log.info("AI agent completed successfully");

			// Check if the requested file was created
			Path targetFile = spec.cwd().resolve(path);
			Map<String, Object> outputs;
			if (Files.exists(targetFile)) {
				String fileContent = Files.readString(targetFile);
				log.info("AI agent successfully created {} with {} characters", path, fileContent.length());
				outputs = Map.of("file_created", true, "path", targetFile.toAbsolutePath().toString(), "content_length",
						fileContent.length(), "ai_response", response.getResult());
			}
			else {
				log.warn("AI agent completed but {} was not found", path);
				outputs = Map.of("file_created", false, "path", targetFile.toAbsolutePath().toString(), "ai_response",
						response.getResult());
			}

			return Result.ok("AI agent completed: " + response.getResult(), outputs);
		}
		catch (Exception e) {
			log.error("Failed to execute AI agent", e);
			return Result.fail("Failed to execute AI agent: " + e.getMessage());
		}
	}

	private AgentApi createAgentModel(String provider, Path workingDirectory) {
		try {
			switch (provider.toLowerCase()) {
				case "claude":
					return createClaudeAgent(workingDirectory);
				default:
					log.error("Unknown provider: {}", provider);
					return null;
			}
		}
		catch (Exception e) {
			log.error("Failed to create agent model for provider: {}", provider, e);
			return null;
		}
	}

	private AgentApi createClaudeAgent(Path workingDirectory) {
		// Check if Claude CLI is available
		if (!isClaudeCliAvailable()) {
			log.warn("Claude CLI not available");
			return null;
		}

		ClaudeAgentOptions options = ClaudeAgentOptions.builder()
			.model("claude-sonnet-4-20250514")
			.yolo(true) // Bypass permissions for automated execution
			.build();

		return ClaudeAgentModel.builder().workingDirectory(workingDirectory).defaultOptions(options).build();
	}

	private boolean isClaudeCliAvailable() {
		return ClaudeCliDiscovery.isClaudeCliAvailable();
	}

}