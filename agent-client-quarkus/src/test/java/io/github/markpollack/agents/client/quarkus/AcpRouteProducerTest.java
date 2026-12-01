/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.quarkus;

import java.util.Map;
import java.util.Optional;

import io.github.markpollack.agents.client.acp.AcpRoute;
import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The route settings producer reads the shared property names through Quarkus config. */
class AcpRouteProducerTest {

	private static AcpRouteProducer producer(Map<String, String> properties) {
		Config config = mock(Config.class);
		when(config.getOptionalValue(anyString(), eq(String.class)))
			.thenAnswer(call -> Optional.ofNullable(properties.get(call.<String>getArgument(0))));
		var producer = new AcpRouteProducer();
		producer.config = config;
		return producer;
	}

	@Test
	void theSharedPropertiesChooseTheCliAndItsOptions() {
		var settings = producer(Map.of("agent-client.acp.cli", "codex", "agent-client.acp.routes", "java-adapter",
				"agent-client.acp.operator-settings", "false", "agent-client.codex.model", "gpt-x"))
			.acpRouteSettings();
		assertThat(settings.cli()).isEqualTo("codex");
		assertThat(settings.routes()).containsExactly(AcpRoute.JAVA_ADAPTER);
		assertThat(settings.options().operatorSettings()).isFalse();
		assertThat(settings.codex().model()).isEqualTo("gpt-x");
	}

	@Test
	void theCliIsRequired() {
		assertThatThrownBy(() -> producer(Map.of()).acpRouteSettings())
			.hasMessageContaining("agent-client.acp.cli is required");
	}

}
