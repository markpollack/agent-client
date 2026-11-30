/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex.autoconfigure;

import io.github.markpollack.agents.codex.CodexAgentModel;
import io.github.markpollack.agents.codex.CodexAgentOptions;
import io.github.markpollack.agents.codexsdk.CodexClient;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalHandler;
import io.github.markpollack.agents.codexsdk.types.ExecuteOptions;
import io.github.markpollack.agents.model.AgentModel;
import io.github.markpollack.sandbox.Sandbox;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Spring Boot auto-configuration for Codex agent model.
 *
 * @author Spring AI Community
 * @since 0.1.0
 */
@AutoConfiguration
@ConditionalOnClass(CodexAgentModel.class)
@EnableConfigurationProperties(CodexAgentProperties.class)
public class CodexAgentAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public CodexClient codexClient(CodexAgentProperties properties) {
		ExecuteOptions options = ExecuteOptions.builder()
			.model(properties.getModel())
			.reasoningEffort(properties.getReasoningEffort())
			.timeout(properties.getTimeout())
			.fullAuto(properties.isFullAuto())
			.skipGitCheck(properties.isSkipGitCheck())
			.dangerouslyBypassSandbox(properties.isDangerouslyBypassSandbox())
			.additionalDirectories(properties.getAdditionalDirectories().stream().map(Path::of).toList())
			.build();

		// The configured executable path, when set, is used as is; otherwise the client
		// discovers the CLI.
		return CodexClient.create(options, Paths.get(System.getProperty("user.dir")), properties.getExecutablePath());
	}

	@Bean
	@ConditionalOnMissingBean
	// AgentModel kept for compatibility until the AgentApi migration release
	@SuppressWarnings("removal")
	public AgentModel agentModel(CodexClient codexClient, CodexAgentProperties properties,
			ObjectProvider<Sandbox> sandboxProvider, ObjectProvider<AppServerApprovalHandler> approvals) {

		CodexAgentOptions options = CodexAgentOptions.builder()
			.model(properties.getModel())
			.reasoningEffort(properties.getReasoningEffort())
			.timeout(properties.getTimeout())
			.fullAuto(properties.isFullAuto())
			.skipGitCheck(properties.isSkipGitCheck())
			.dangerouslyBypassSandbox(properties.isDangerouslyBypassSandbox())
			.additionalDirectories(properties.getAdditionalDirectories().stream().map(Path::of).toList())
			.executablePath(properties.getExecutablePath())
			.route(properties.getRoute())
			.build();

		return new CodexAgentModel(codexClient, options, sandboxProvider.getIfAvailable(), approvals.getIfAvailable());
	}

}
