/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The route layer's configuration, read from the same property names in Spring Boot,
 * Quarkus and Micronaut, so one property chooses the CLI in every framework:
 *
 * <table>
 * <caption>Properties</caption>
 * <tr>
 * <th>Property</th>
 * <th>Meaning</th>
 * </tr>
 * <tr>
 * <td>{@code agent-client.acp.cli}</td>
 * <td>The CLI: {@code claude}, {@code codex} or {@code grok}. Required.</td>
 * </tr>
 * <tr>
 * <td>{@code agent-client.acp.routes}</td>
 * <td>Routes to try, in order: {@code java-adapter}, {@code official-adapter},
 * {@code native}. Default: all three, in that order.</td>
 * </tr>
 * <tr>
 * <td>{@code agent-client.acp.extra-instructions}</td>
 * <td>Instructions appended to the agent's system prompt.</td>
 * </tr>
 * <tr>
 * <td>{@code agent-client.acp.operator-settings}</td>
 * <td>{@code false} keeps the operator's own CLI settings out.</td>
 * </tr>
 * <tr>
 * <td>{@code agent-client.acp.ask-before-acting}</td>
 * <td>{@code true} asks the client before the agent acts.</td>
 * </tr>
 * <tr>
 * <td>{@code agent-client.codex.model}, {@code agent-client.codex.reasoning-effort},
 * {@code agent-client.codex.executable-path}</td>
 * <td>Codex's model, effort and executable on the Java adapter route. Unset, Codex uses
 * the account's default (or the operator's configuration, when it applies).</td>
 * </tr>
 * </table>
 *
 * <p>
 * An unset option keeps the route's own default. The application adds what only it knows
 * and connects:
 *
 * <pre>{@code
 * try (var agent = AcpRoutes.connect(settings.request()
 *         .workingDirectory(workspace)
 *         .sessionUpdates(this::forward)
 *         .permissions(this::askAPerson)
 *         .build())) {
 *     agent.prompt("Summarise claim 42");
 * }
 * }</pre>
 *
 * @param cli the CLI's name
 * @param routes the routes to try, in order
 * @param options the portable session options
 * @param codex Codex's settings for the Java adapter route
 */
public record AcpRouteSettings(String cli, List<AcpRoute> routes, AcpSessionOptions options, CodexSettings codex) {

	/** The property prefix. */
	public static final String PREFIX = "agent-client.acp";

	/** The property that chooses the CLI. */
	public static final String CLI = PREFIX + ".cli";

	static final String ROUTES = PREFIX + ".routes";

	static final String EXTRA_INSTRUCTIONS = PREFIX + ".extra-instructions";

	static final String OPERATOR_SETTINGS = PREFIX + ".operator-settings";

	static final String ASK_BEFORE_ACTING = PREFIX + ".ask-before-acting";

	static final String CODEX_MODEL = "agent-client.codex.model";

	static final String CODEX_EFFORT = "agent-client.codex.reasoning-effort";

	static final String CODEX_EXECUTABLE = "agent-client.codex.executable-path";

	public AcpRouteSettings {
		AcpCli.named(Objects.requireNonNull(cli, CLI));
		routes = List.copyOf(routes);
		if (routes.isEmpty())
			throw new IllegalArgumentException(ROUTES + " names no route");
		Objects.requireNonNull(options, "options");
		Objects.requireNonNull(codex, "codex");
	}

	/**
	 * Read the settings through a framework's property lookup.
	 * @param property returns a property's value, or empty when it is not set
	 * @return the settings
	 * @throws IllegalArgumentException when {@code agent-client.acp.cli} is missing or
	 * names an unknown CLI, or a route or boolean value is not recognised
	 */
	public static AcpRouteSettings from(Function<String, Optional<String>> property) {
		String cli = property.apply(CLI)
			.filter(value -> !value.isBlank())
			.orElseThrow(() -> new IllegalArgumentException(CLI + " is required"));
		List<AcpRoute> routes = property.apply(ROUTES)
			.map(AcpRouteSettings::routes)
			.orElse(List.of(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER, AcpRoute.NATIVE));
		var options = new AcpSessionOptions(property.apply(EXTRA_INSTRUCTIONS).orElse(null),
				property.apply(OPERATOR_SETTINGS).map(value -> bool(OPERATOR_SETTINGS, value)).orElse(null),
				property.apply(ASK_BEFORE_ACTING).map(value -> bool(ASK_BEFORE_ACTING, value)).orElse(null));
		var codex = new CodexSettings(property.apply(CODEX_MODEL).orElse(null),
				property.apply(CODEX_EFFORT).orElse(null), property.apply(CODEX_EXECUTABLE).orElse(null));
		return new AcpRouteSettings(cli, routes, options, codex);
	}

	/**
	 * A request builder for the configured CLI, routes and options, with Codex's Java
	 * adapter backend using the configured Codex settings. Add the working directory and
	 * handlers, then {@link AcpRoutes#connect connect}.
	 * @return the builder
	 */
	public AcpRouteRequest.Builder request() {
		return AcpRouteRequest.builder(this.cli)
			.routes(this.routes.toArray(AcpRoute[]::new))
			.options(this.options)
			.backend(new CodexAcpBackend(this.codex));
	}

	private static List<AcpRoute> routes(String value) {
		return Arrays.stream(value.split(","))
			.map(String::strip)
			.filter(name -> !name.isEmpty())
			.map(name -> AcpRoute.valueOf(name.toUpperCase(Locale.ROOT).replace('-', '_')))
			.toList();
	}

	private static boolean bool(String name, String value) {
		return switch (value.strip().toLowerCase(Locale.ROOT)) {
			case "true" -> true;
			case "false" -> false;
			default -> throw new IllegalArgumentException(name + " must be true or false, not '" + value + "'");
		};
	}

}
