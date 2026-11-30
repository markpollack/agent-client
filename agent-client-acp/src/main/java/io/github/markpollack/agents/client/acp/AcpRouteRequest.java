/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * What to connect to and how: the CLI, the routes to try in order, the session's
 * directory and portable options, and the caller's handlers for session updates and
 * permission requests.
 *
 * @param cli the CLI
 * @param routes the routes to try, in order of preference
 * @param workingDirectory the session's working directory
 * @param options portable session options
 * @param sessionUpdates receives each session update
 * @param permissions answers each permission request, with its tool named
 * @param requestTimeout how long a request to the agent, including a prompt turn, may
 * take
 * @param backends the Java adapter's backend for each CLI name
 */
public record AcpRouteRequest(AcpCli cli, List<AcpRoute> routes, Path workingDirectory, AcpSessionOptions options,
		Consumer<AcpSchema.SessionNotification> sessionUpdates,
		Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> permissions,
		Duration requestTimeout, Map<String, AcpBackend> backends) {

	public AcpRouteRequest {
		Objects.requireNonNull(cli, "cli");
		routes = List.copyOf(routes);
		if (routes.isEmpty())
			throw new IllegalArgumentException("At least one route");
		Objects.requireNonNull(workingDirectory, "workingDirectory");
		Objects.requireNonNull(options, "options");
		Objects.requireNonNull(sessionUpdates, "sessionUpdates");
		Objects.requireNonNull(permissions, "permissions");
		Objects.requireNonNull(requestTimeout, "requestTimeout");
		backends = Map.copyOf(backends);
	}

	public static Builder builder(String cli) {
		return builder(AcpCli.named(cli));
	}

	public static Builder builder(AcpCli cli) {
		return new Builder(cli);
	}

	/** Builds a route request. */
	public static final class Builder {

		private final AcpCli cli;

		private List<AcpRoute> routes = List.of(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER, AcpRoute.NATIVE);

		private Path workingDirectory = Path.of(".").toAbsolutePath().normalize();

		private AcpSessionOptions options = AcpSessionOptions.defaults();

		private Consumer<AcpSchema.SessionNotification> sessionUpdates = update -> {
		};

		private Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> permissions = request -> new AcpSchema.RequestPermissionResponse(
				new AcpSchema.PermissionCancelled("cancelled"), null);

		private Duration requestTimeout = Duration.ofMinutes(30);

		private Map<String, AcpBackend> backends = Map.of("claude", new ClaudeAcpBackend(), "codex",
				new CodexAcpBackend());

		private Builder(AcpCli cli) {
			this.cli = Objects.requireNonNull(cli);
		}

		/** Routes to try, in order. Default: Java adapter, official adapter, native. */
		public Builder routes(AcpRoute... routes) {
			this.routes = List.of(routes);
			return this;
		}

		public Builder workingDirectory(Path directory) {
			this.workingDirectory = directory.toAbsolutePath().normalize();
			return this;
		}

		public Builder options(AcpSessionOptions options) {
			this.options = Objects.requireNonNull(options);
			return this;
		}

		public Builder sessionUpdates(Consumer<AcpSchema.SessionNotification> handler) {
			this.sessionUpdates = Objects.requireNonNull(handler);
			return this;
		}

		/**
		 * Answers permission requests. Without one, every request is cancelled: nothing
		 * is approved on the caller's behalf.
		 */
		public Builder permissions(
				Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> handler) {
			this.permissions = Objects.requireNonNull(handler);
			return this;
		}

		public Builder requestTimeout(Duration timeout) {
			this.requestTimeout = Objects.requireNonNull(timeout);
			return this;
		}

		/** The Java adapter's backend for a CLI, replacing the default. */
		public Builder backend(AcpBackend backend) {
			var copy = new java.util.HashMap<>(this.backends);
			copy.put(backend.name(), backend);
			this.backends = copy;
			return this;
		}

		public AcpRouteRequest build() {
			return new AcpRouteRequest(this.cli, this.routes, this.workingDirectory, this.options, this.sessionUpdates,
					this.permissions, this.requestTimeout, this.backends);
		}

	}

}
