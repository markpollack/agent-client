/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

import com.agentclientprotocol.sdk.identity.AcpIdentityCapture;
import com.agentclientprotocol.sdk.spec.AcpCaller;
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
 * @param requestTimeout how long a request to the agent, such as {@code session/new},
 * may take; a prompt turn has no time limit (stop one with a cancellation signal)
 * @param backends the Java adapter's backend for each CLI name
 * @param sessionMeta the client's own {@code session/new} {@code _meta}, merged with the
 * route's as {@link AcpRoutes} describes
 * @param caller whom the session is for, sent in {@code session/new} and with each
 * {@link AcpRouteConnection#prompt(String)} unless a prompt names its own; null for none
 * @param identityCapture captures the signed-in user on the thread that sends each
 * request, so the client derives the caller of session requests and permission answers
 * from it; null for none
 */
public record AcpRouteRequest(AcpCli cli, List<AcpRoute> routes, Path workingDirectory, AcpSessionOptions options,
		Consumer<AcpSchema.SessionNotification> sessionUpdates,
		Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> permissions,
		Duration requestTimeout, Map<String, AcpBackend> backends, Map<String, Object> sessionMeta, AcpCaller caller,
		AcpIdentityCapture identityCapture) {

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
		sessionMeta = Map.copyOf(sessionMeta);
		var named = AcpCaller.fromMeta(sessionMeta);
		if (caller != null && named.isPresent() && !named.get().equals(caller))
			throw new IllegalArgumentException("The session _meta names caller " + named.get().id()
					+ " and the request names caller " + caller.id());
	}

	/**
	 * A request with no session {@code _meta}, caller or identity capture, as before they
	 * existed.
	 */
	public AcpRouteRequest(AcpCli cli, List<AcpRoute> routes, Path workingDirectory, AcpSessionOptions options,
			Consumer<AcpSchema.SessionNotification> sessionUpdates,
			Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> permissions,
			Duration requestTimeout, Map<String, AcpBackend> backends) {
		this(cli, routes, workingDirectory, options, sessionUpdates, permissions, requestTimeout, backends, Map.of(),
				null, null);
	}

	/**
	 * The client's session {@code _meta}, with the request's caller added if it names
	 * none.
	 */
	Map<String, Object> clientSessionMeta() {
		if (this.caller == null || AcpCaller.fromMeta(this.sessionMeta).isPresent())
			return this.sessionMeta;
		return this.caller.addToMeta(new LinkedHashMap<>(this.sessionMeta));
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

		private Map<String, Object> sessionMeta = Map.of();

		private AcpCaller caller;

		private AcpIdentityCapture identityCapture;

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

		/**
		 * The client's own {@code session/new} {@code _meta}, such as what an upstream
		 * client sent the application. It is merged with what the route sets for the
		 * portable options; a key both set to different values refuses that route.
		 */
		public Builder sessionMeta(Map<String, Object> meta) {
			this.sessionMeta = Objects.requireNonNull(meta);
			return this;
		}

		/**
		 * Whom the session is for. It goes in {@code session/new} {@code _meta} and in
		 * each prompt sent with {@link AcpRouteConnection#prompt(String)}, unless that
		 * prompt names its own. On the Java adapter it reaches the permission requests
		 * the agent sends.
		 */
		public Builder caller(AcpCaller caller) {
			this.caller = Objects.requireNonNull(caller);
			return this;
		}

		/**
		 * Captures the signed-in user, such as the framework's security context, on the
		 * thread that sends each request, so the client adds that user's caller to
		 * session requests and permission answers that name none.
		 */
		public Builder identityCapture(AcpIdentityCapture capture) {
			this.identityCapture = Objects.requireNonNull(capture);
			return this;
		}

		public AcpRouteRequest build() {
			return new AcpRouteRequest(this.cli, this.routes, this.workingDirectory, this.options, this.sessionUpdates,
					this.permissions, this.requestTimeout, this.backends, this.sessionMeta, this.caller,
					this.identityCapture);
		}

	}

}
