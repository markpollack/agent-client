/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.autoconfigure;

import io.github.markpollack.agents.client.acp.AcpRoute;
import io.github.markpollack.agents.client.acp.AcpRouteSettings;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** The route settings come from the shared property names, only when a CLI is set. */
class AcpRouteAutoConfigurationTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AcpRouteAutoConfiguration.class));

	@Test
	void theSharedPropertiesChooseTheCliAndItsOptions() {
		this.runner
			.withPropertyValues("agent-client.acp.cli=codex", "agent-client.acp.routes=java-adapter,official-adapter",
					"agent-client.acp.extra-instructions=You handle claims.",
					"agent-client.acp.operator-settings=false", "agent-client.codex.model=gpt-x")
			.run(context -> {
				var settings = context.getBean(AcpRouteSettings.class);
				assertThat(settings.cli()).isEqualTo("codex");
				assertThat(settings.routes()).containsExactly(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER);
				assertThat(settings.options().extraInstructions()).isEqualTo("You handle claims.");
				assertThat(settings.options().operatorSettings()).isFalse();
				assertThat(settings.codex().model()).isEqualTo("gpt-x");
			});
	}

	@Test
	void nothingIsCreatedWithoutACli() {
		this.runner.withPropertyValues("agent-client.acp.routes=native")
			.run(context -> assertThat(context).doesNotHaveBean(AcpRouteSettings.class));
	}

	@Test
	void nothingIsCreatedWithoutTheRouteLayer() {
		this.runner.withPropertyValues("agent-client.acp.cli=claude")
			.withClassLoader(new FilteredClassLoader(AcpRouteSettings.class))
			.run(context -> assertThat(context).doesNotHaveBean(AcpRouteSettings.class));
	}

	@Test
	void anApplicationsOwnSettingsWin() {
		var own = AcpRouteSettings.from(name -> java.util.Optional.of("claude").filter(v -> name.endsWith(".cli")));
		this.runner.withPropertyValues("agent-client.acp.cli=codex")
			.withBean(AcpRouteSettings.class, () -> own)
			.run(context -> assertThat(context.getBean(AcpRouteSettings.class)).isSameAs(own));
	}

}
