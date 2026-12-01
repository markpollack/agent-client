/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.micronaut;

import io.github.markpollack.agents.client.acp.AcpRouteSettings;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/**
 * Creates the route layer's {@link AcpRouteSettings} from {@code agent-client.acp.*} (and
 * Codex's {@code agent-client.codex.model}, {@code reasoning-effort} and
 * {@code executable-path}), the same property names as in Spring Boot and Quarkus, when
 * {@code agent-client-acp} is on the classpath and {@code agent-client.acp.cli} is set.
 */
@Factory
@Requires(classes = AcpRouteSettings.class)
@Requires(property = AcpRouteSettings.CLI)
public class AcpRouteFactory {

	/**
	 * Creates the settings.
	 * @param context supplies the properties
	 * @return the settings read from configuration
	 */
	@Singleton
	public AcpRouteSettings acpRouteSettings(ApplicationContext context) {
		return AcpRouteSettings.from(name -> context.getProperty(name, String.class));
	}

}
