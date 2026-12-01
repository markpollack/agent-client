/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The route layer's configuration, read the same way in every framework. */
class AcpRouteSettingsTest {

	private static AcpRouteSettings read(Map<String, String> properties) {
		return AcpRouteSettings.from(name -> Optional.ofNullable(properties.get(name)));
	}

	@Test
	void everyPropertyIsRead() {
		var settings = read(Map.of("agent-client.acp.cli", "codex", "agent-client.acp.routes",
				" java-adapter , official-adapter ", "agent-client.acp.extra-instructions", "You handle claims.",
				"agent-client.acp.operator-settings", "false", "agent-client.acp.ask-before-acting", "TRUE",
				"agent-client.codex.model", "gpt-x", "agent-client.codex.reasoning-effort", "low",
				"agent-client.codex.executable-path", "/opt/codex"));
		assertThat(settings.cli()).isEqualTo("codex");
		assertThat(settings.routes()).containsExactly(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER);
		assertThat(settings.options()).isEqualTo(new AcpSessionOptions("You handle claims.", false, true));
		assertThat(settings.codex().model()).isEqualTo("gpt-x");
		assertThat(settings.codex().reasoningEffort()).isEqualTo("low");
		assertThat(settings.codex().executable()).isEqualTo("/opt/codex");
		var request = settings.request().workingDirectory(Path.of("/work")).build();
		assertThat(request.cli().name()).isEqualTo("codex");
		assertThat(request.routes()).containsExactly(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER);
		assertThat(request.options()).isEqualTo(settings.options());
		assertThat(request.backends().get("codex").options(Path.of("/work"), request.options()).getModel())
			.isEqualTo("gpt-x");
	}

	@Test
	void onlyTheCliIsRequired() {
		var settings = read(Map.of("agent-client.acp.cli", "claude"));
		assertThat(settings.routes()).containsExactly(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER,
				AcpRoute.NATIVE);
		assertThat(settings.options().isEmpty()).isTrue();
		assertThat(settings.codex()).isEqualTo(CodexSettings.defaults());
		assertThat(settings.request().build().backends()).containsKeys("claude", "codex");
	}

	@Test
	void aMissingOrUnknownCliIsRefused() {
		assertThatThrownBy(() -> read(Map.of())).hasMessageContaining("agent-client.acp.cli is required");
		assertThatThrownBy(() -> read(Map.of("agent-client.acp.cli", " "))).hasMessageContaining("required");
		assertThatThrownBy(() -> read(Map.of("agent-client.acp.cli", "gemini")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("gemini");
	}

	@Test
	void badValuesAreRefusedNotGuessed() {
		assertThatThrownBy(
				() -> read(Map.of("agent-client.acp.cli", "claude", "agent-client.acp.operator-settings", "no")))
			.hasMessageContaining("agent-client.acp.operator-settings must be true or false");
		assertThatThrownBy(() -> read(Map.of("agent-client.acp.cli", "claude", "agent-client.acp.routes", "remote")))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> read(Map.of("agent-client.acp.cli", "claude", "agent-client.acp.routes", " , ")))
			.hasMessageContaining("names no route");
		assertThatThrownBy(() -> new AcpRouteSettings("claude", List.of(AcpRoute.NATIVE), null, null))
			.isInstanceOf(NullPointerException.class);
	}

}
