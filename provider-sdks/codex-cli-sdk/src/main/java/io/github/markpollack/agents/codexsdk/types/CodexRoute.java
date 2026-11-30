/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.types;

import java.util.Locale;

/**
 * How Agent Client reaches Codex. {@link #EXEC} is the default everywhere; the app server
 * is chosen only by configuration.
 */
public enum CodexRoute {

	/**
	 * {@code codex exec --json}: one process per call, or per turn of a retained session
	 * through {@code exec resume}. Simple and one-shot.
	 */
	EXEC("exec"),

	/**
	 * {@code codex app-server}: OpenAI's JSON-RPC protocol over stdio, the one its IDE
	 * extension uses. One long-lived process holds a thread across turns, streams items,
	 * and asks the client to approve commands and file changes. Marked experimental by
	 * Codex.
	 */
	APP_SERVER("app-server");

	private final String value;

	CodexRoute(String value) {
		this.value = value;
	}

	/** The configuration spelling: {@code exec} or {@code app-server}. */
	public String value() {
		return this.value;
	}

	/**
	 * Parse a configured route: {@code exec}, {@code app-server} or {@code app_server},
	 * in any case.
	 * @param value the configured value
	 * @return the route
	 * @throws IllegalArgumentException for any other value
	 */
	public static CodexRoute parse(String value) {
		String normalized = value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
		for (CodexRoute route : values())
			if (route.value.equals(normalized))
				return route;
		throw new IllegalArgumentException("Unknown Codex route '" + value + "'; use exec or app-server");
	}

}
