/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Portable session options: set once, mapped by each route to its own wire form. An unset
 * option (null) leaves the route's own default. A set option that a route cannot honour
 * makes the connection refuse that route before any session starts; it is never ignored.
 *
 * @param extraInstructions instructions appended to the agent's system prompt
 * @param operatorSettings whether the operator's own CLI settings (for example
 * {@code CLAUDE.md}, permissions, MCP servers in the user configuration) apply; false
 * keeps them out
 * @param askBeforeActing whether the agent asks the client before acting (writing files,
 * running commands); false lets it act without asking
 */
public record AcpSessionOptions(String extraInstructions, Boolean operatorSettings, Boolean askBeforeActing) {

	/** The {@code _meta} key under which the Java adapter receives these options. */
	public static final String META_KEY = "agentClient";

	/** No option set: every route keeps its own defaults. */
	public static AcpSessionOptions defaults() {
		return new AcpSessionOptions(null, null, null);
	}

	public static Builder builder() {
		return new Builder();
	}

	/** Whether no option is set. */
	public boolean isEmpty() {
		return this.extraInstructions == null && this.operatorSettings == null && this.askBeforeActing == null;
	}

	/**
	 * The options as the Java adapter reads them from {@code session/new} {@code _meta}.
	 */
	public Map<String, Object> toMeta() {
		Map<String, Object> meta = new LinkedHashMap<>();
		if (this.extraInstructions != null)
			meta.put("extraInstructions", this.extraInstructions);
		if (this.operatorSettings != null)
			meta.put("operatorSettings", this.operatorSettings);
		if (this.askBeforeActing != null)
			meta.put("askBeforeActing", this.askBeforeActing);
		return meta;
	}

	/**
	 * Read the options from a {@code session/new} {@code _meta} map, under
	 * {@link #META_KEY}.
	 * @param meta the request's {@code _meta}, or null
	 * @return the options; {@link #defaults()} when none are present
	 */
	public static AcpSessionOptions fromMeta(Map<String, Object> meta) {
		if (meta == null || !(meta.get(META_KEY) instanceof Map<?, ?> options))
			return defaults();
		return new AcpSessionOptions(options.get("extraInstructions") instanceof String s ? s : null,
				options.get("operatorSettings") instanceof Boolean b ? b : null,
				options.get("askBeforeActing") instanceof Boolean b ? b : null);
	}

	/** Builds portable session options. */
	public static final class Builder {

		private String extraInstructions;

		private Boolean operatorSettings;

		private Boolean askBeforeActing;

		private Builder() {
		}

		public Builder extraInstructions(String instructions) {
			this.extraInstructions = instructions;
			return this;
		}

		public Builder operatorSettings(boolean apply) {
			this.operatorSettings = apply;
			return this;
		}

		public Builder askBeforeActing(boolean ask) {
			this.askBeforeActing = ask;
			return this;
		}

		public AcpSessionOptions build() {
			return new AcpSessionOptions(this.extraInstructions, this.operatorSettings, this.askBeforeActing);
		}

	}

}
