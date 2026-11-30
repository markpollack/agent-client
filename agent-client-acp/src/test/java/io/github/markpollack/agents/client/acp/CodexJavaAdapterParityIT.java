/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.time.Duration;

import io.github.markpollack.agents.client.DefaultAgentOptions;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.agents.tck.Provider;
import io.github.markpollack.agents.tck.ProviderParityTCK;
import org.junit.jupiter.api.BeforeEach;

/**
 * The ten parity scenarios on codex through the JAVA_ADAPTER route. Live; run on the
 * existing login.
 */
class CodexJavaAdapterParityIT extends ProviderParityTCK {

	@Override
	protected String getProvider() {
		return Provider.CODEX;
	}

	@BeforeEach
	void setUp() {
		this.agentModel = new RouteAgentModel(AcpCli.codex(), AcpRoute.JAVA_ADAPTER,
				AcpSessionOptions.builder().askBeforeActing(false).build());
	}

	@Override
	protected AgentOptions createShortTimeoutOptions() {
		return DefaultAgentOptions.builder().timeout(Duration.ofSeconds(10)).build();
	}

}
