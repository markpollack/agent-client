/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A CLI and the routes that reach it. The stdio routes carry their command line; the Java
 * adapter route carries none, because it runs in the JVM.
 *
 * @param name the CLI's name, such as {@code claude}
 * @param commands the command line for each stdio route, and an empty list for
 * {@link AcpRoute#JAVA_ADAPTER}
 */
public record AcpCli(String name, Map<AcpRoute, List<String>> commands) {

	/** The official Node adapter version the Claude Code route pins. */
	public static final String CLAUDE_AGENT_ACP = "@agentclientprotocol/claude-agent-acp@0.113.0";

	/** The official adapter version the Codex route pins. */
	public static final String CODEX_ACP = "@agentclientprotocol/codex-acp@2.12.1";

	public AcpCli {
		Objects.requireNonNull(name, "name");
		var copy = new EnumMap<AcpRoute, List<String>>(AcpRoute.class);
		commands.forEach((route, command) -> copy.put(route, List.copyOf(command)));
		commands = Map.copyOf(copy);
	}

	/** Claude Code: the official Node adapter, or the Java adapter. */
	public static AcpCli claude() {
		return new AcpCli("claude", Map.of(AcpRoute.OFFICIAL_ADAPTER, List.of("npx", "-y", CLAUDE_AGENT_ACP),
				AcpRoute.JAVA_ADAPTER, List.of()));
	}

	/** Codex: the official adapter, or the Java adapter on Codex's app server. */
	public static AcpCli codex() {
		return new AcpCli("codex",
				Map.of(AcpRoute.OFFICIAL_ADAPTER, List.of("npx", "-y", CODEX_ACP), AcpRoute.JAVA_ADAPTER, List.of()));
	}

	/** Grok Build, which speaks ACP natively ({@code grok agent stdio}). */
	public static AcpCli grok() {
		return new AcpCli("grok", Map.of(AcpRoute.NATIVE, List.of("grok", "agent", "stdio")));
	}

	/**
	 * A CLI known by name: {@code claude}, {@code codex} or {@code grok}. Other native
	 * ACP CLIs are added with {@link #AcpCli(String, Map)}.
	 * @param name the name
	 * @return the CLI
	 * @throws IllegalArgumentException for any other name; build one with
	 * {@link #AcpCli(String, Map)}
	 */
	public static AcpCli named(String name) {
		return switch (name.toLowerCase(Locale.ROOT)) {
			case "claude", "claude-code" -> claude();
			case "codex" -> codex();
			case "grok" -> grok();
			default -> throw new IllegalArgumentException("Unknown ACP CLI '" + name + "'");
		};
	}

	/** Whether this CLI offers the route. */
	public boolean offers(AcpRoute route) {
		return this.commands.containsKey(route);
	}

	/** The same CLI with another command line for a stdio route. */
	public AcpCli withCommand(AcpRoute route, List<String> command) {
		if (route == AcpRoute.JAVA_ADAPTER)
			throw new IllegalArgumentException("The Java adapter route has no command line");
		var copy = new EnumMap<AcpRoute, List<String>>(AcpRoute.class);
		copy.putAll(this.commands);
		copy.put(route, List.copyOf(command));
		return new AcpCli(this.name, copy);
	}

}
