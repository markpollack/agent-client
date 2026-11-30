/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex.autoconfigure;

import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code agent-client.codex.route} selects the route; {@code exec} stays the default. */
class CodexRoutePropertyTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(PropertiesOnly.class);

	/** Binds the properties without creating a Codex client, which needs the CLI. */
	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(CodexAgentProperties.class)
	static class PropertiesOnly {

	}

	@Test
	void execIsTheDefault() {
		this.runner.run(context -> assertThat(context.getBean(CodexAgentProperties.class).getRoute())
			.isEqualTo(CodexRoute.EXEC));
	}

	@Test
	void appServerIsSelectedByConfiguration() {
		this.runner.withPropertyValues("agent-client.codex.route=app-server")
			.run(context -> assertThat(context.getBean(CodexAgentProperties.class).getRoute())
				.isEqualTo(CodexRoute.APP_SERVER));
	}

}
