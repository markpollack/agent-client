/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import io.github.markpollack.agents.codexsdk.types.SandboxMode;

/**
 * How a thread starts: its directory, model, approval policy, sandbox, extra developer
 * instructions and per-thread configuration overrides such as {@code mcp_servers}.
 *
 * @param cwd the thread's working directory
 * @param model the model, or null for Codex's default
 * @param approvalPolicy {@code never}, {@code on-request} or {@code untrusted}
 * @param sandbox the sandbox mode
 * @param developerInstructions extra instructions, or null
 * @param config per-thread configuration overrides, keyed as in {@code config.toml}
 */
public record AppServerThreadSpec(Path cwd, String model, String approvalPolicy, SandboxMode sandbox,
		String developerInstructions, Map<String, Object> config) {

	public AppServerThreadSpec {
		Objects.requireNonNull(cwd, "cwd");
		Objects.requireNonNull(approvalPolicy, "approvalPolicy");
		Objects.requireNonNull(sandbox, "sandbox");
		if (!approvalPolicy.equals("never") && !approvalPolicy.equals("on-request")
				&& !approvalPolicy.equals("untrusted"))
			throw new IllegalArgumentException("Approval policy must be never, on-request or untrusted");
		config = Map.copyOf(config == null ? Map.of() : config);
	}

	public static Builder builder(Path cwd) {
		return new Builder(cwd);
	}

	/** Builds a thread specification. */
	public static final class Builder {

		private final Path cwd;

		private String model;

		private String approvalPolicy = "never";

		private SandboxMode sandbox = SandboxMode.READ_ONLY;

		private String developerInstructions;

		private final Map<String, Object> config = new LinkedHashMap<>();

		private Builder(Path cwd) {
			this.cwd = Objects.requireNonNull(cwd, "cwd").toAbsolutePath().normalize();
		}

		public Builder model(String model) {
			this.model = model;
			return this;
		}

		/** {@code never} (the default), {@code on-request} or {@code untrusted}. */
		public Builder approvalPolicy(String policy) {
			this.approvalPolicy = Objects.requireNonNull(policy);
			return this;
		}

		public Builder sandbox(SandboxMode sandbox) {
			this.sandbox = Objects.requireNonNull(sandbox);
			return this;
		}

		public Builder developerInstructions(String instructions) {
			this.developerInstructions = instructions;
			return this;
		}

		/** One per-thread configuration override, such as {@code mcp_servers}. */
		public Builder config(String key, Object value) {
			this.config.put(Objects.requireNonNull(key), Objects.requireNonNull(value));
			return this;
		}

		/**
		 * A stdio MCP server for this thread only, as {@code config.mcp_servers.<name>}.
		 * Nothing is written to the user's configuration.
		 */
		public Builder mcpStdioServer(String name, String command, List<String> args, Map<String, String> env) {
			Map<String, Object> server = new LinkedHashMap<>();
			server.put("command", Objects.requireNonNull(command));
			if (args != null && !args.isEmpty())
				server.put("args", List.copyOf(args));
			if (env != null && !env.isEmpty())
				server.put("env", Map.copyOf(env));
			return mcpServer(name, server);
		}

		/**
		 * A streamable HTTP MCP server for this thread only. Codex has no SSE transport
		 * here.
		 */
		public Builder mcpHttpServer(String name, String url, Map<String, String> headers) {
			Map<String, Object> server = new LinkedHashMap<>();
			server.put("url", Objects.requireNonNull(url));
			if (headers != null && !headers.isEmpty())
				server.put("http_headers", Map.copyOf(headers));
			return mcpServer(name, server);
		}

		@SuppressWarnings("unchecked")
		private Builder mcpServer(String name, Map<String, Object> server) {
			var servers = (Map<String, Object>) this.config.computeIfAbsent("mcp_servers",
					key -> new LinkedHashMap<String, Object>());
			servers.put(Objects.requireNonNull(name), server);
			return this;
		}

		@SuppressWarnings("unchecked")
		public AppServerThreadSpec build() {
			Map<String, Object> copy = new LinkedHashMap<>(this.config);
			copy.computeIfPresent("mcp_servers", (key, servers) -> Map.copyOf((Map<String, Object>) servers));
			return new AppServerThreadSpec(this.cwd, this.model, this.approvalPolicy, this.sandbox,
					this.developerInstructions, copy);
		}

	}

}
