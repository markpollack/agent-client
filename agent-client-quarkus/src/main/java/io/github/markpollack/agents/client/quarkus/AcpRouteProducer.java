/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.quarkus;

import io.github.markpollack.agents.client.acp.AcpRouteSettings;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.Config;

/**
 * Produces the route layer's {@link AcpRouteSettings} from {@code agent-client.acp.*}
 * (and Codex's {@code agent-client.codex.model}, {@code reasoning-effort} and
 * {@code executable-path}), the same property names as in Spring Boot and Micronaut. The
 * deployment module registers it when {@code agent-client-acp} is on the classpath;
 * {@code agent-client.acp.cli} is required when the settings are injected.
 *
 * <pre>{@code
 * // settings: the injected AcpRouteSettings
 * try (var agent = AcpRoutes.connect(settings.request().workingDirectory(dir).permissions(this::ask).build())) {
 *     agent.prompt("Summarise claim 42");
 * }
 * }</pre>
 */
@Singleton
public class AcpRouteProducer {

	@Inject
	Config config;

	/**
	 * Creates the settings.
	 * @return the settings read from configuration
	 */
	@Produces
	@Singleton
	public AcpRouteSettings acpRouteSettings() {
		return AcpRouteSettings.from(name -> this.config.getOptionalValue(name, String.class));
	}

}
