/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;

import io.github.markpollack.agents.codexsdk.CodexClient;
import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.codexsdk.types.ExecuteOptions;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.tck.Provider;
import io.github.markpollack.agents.tck.ProviderParityTCK;
import io.github.markpollack.sandbox.LocalSandbox;

/**
 * Parity TCK on Codex's app-server route: the same ten scenarios as
 * {@link CodexProviderParityIT}, through {@code codex app-server} instead of
 * {@code codex exec}. Runs on whatever login {@code codex login status} reports.
 *
 * @author Mark Pollack
 */
class CodexAppServerProviderParityIT extends ProviderParityTCK {

	@Override
	protected String getProvider() {
		return Provider.CODEX;
	}

	@BeforeEach
	void setUp() {
		assumeTrue(CodexLiveGate.available(), "codex must be logged in (codex login status)");

		try {
			this.sandbox = new LocalSandbox(tempDir);

			ExecuteOptions executeOptions = ExecuteOptions.builder()
				.dangerouslyBypassSandbox(true)
				.timeout(Duration.ofMinutes(3))
				.skipGitCheck(true)
				.build();

			CodexClient codexClient = CodexClient.create(executeOptions, tempDir);

			CodexAgentOptions options = CodexAgentOptions.builder()
				.model(CodexLiveGate.model())
				.timeout(Duration.ofMinutes(3))
				.dangerouslyBypassSandbox(true)
				.skipGitCheck(true)
				.route(CodexRoute.APP_SERVER)
				.build();

			this.agentModel = new CodexAgentModel(codexClient, options, sandbox);

			assumeTrue(agentModel.isAvailable(), "Codex CLI must be available");
		}
		catch (Exception e) {
			assumeTrue(false, "Failed to initialize Codex CLI: " + e.getMessage());
		}
	}

	@Override
	protected AgentOptions createShortTimeoutOptions() {
		return CodexAgentOptions.builder()
			.route(CodexRoute.APP_SERVER)
			.model(CodexLiveGate.model())
			.timeout(Duration.ofSeconds(10))
			.dangerouslyBypassSandbox(true)
			.skipGitCheck(true)
			.build();
	}

}
