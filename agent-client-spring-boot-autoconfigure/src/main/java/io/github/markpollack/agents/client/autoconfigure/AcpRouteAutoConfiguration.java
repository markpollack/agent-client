/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.autoconfigure;

import java.util.Optional;

import io.github.markpollack.agents.client.acp.AcpRouteSettings;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * The route layer's {@link AcpRouteSettings} from {@code agent-client.acp.*} (and Codex's
 * {@code agent-client.codex.model}, {@code reasoning-effort} and
 * {@code executable-path}), the same property names as in Quarkus and Micronaut, when
 * {@code agent-client-acp} is on the classpath and {@code agent-client.acp.cli} is set.
 */
@AutoConfiguration
@ConditionalOnClass(AcpRouteSettings.class)
@ConditionalOnProperty(name = AcpRouteSettings.CLI)
public class AcpRouteAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public AcpRouteSettings acpRouteSettings(Environment environment) {
		return AcpRouteSettings.from(name -> Optional.ofNullable(environment.getProperty(name)));
	}

}
