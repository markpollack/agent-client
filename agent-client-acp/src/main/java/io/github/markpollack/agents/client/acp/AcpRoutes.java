/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.ArrayList;
import java.util.List;

import com.agentclientprotocol.sdk.agent.transport.InMemoryTransportPair;
import com.agentclientprotocol.sdk.client.AcpClient;
import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.client.transport.AgentParameters;
import com.agentclientprotocol.sdk.client.transport.StdioAcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * One call for an ACP connection to a named CLI. Below it, the route does not matter:
 * stdio to a native ACP CLI, stdio to the CLI's official adapter, or Agent Client's Java
 * adapter in the JVM. The portable session options are mapped to the chosen route's form;
 * a route that cannot honour a set option is skipped with its reason, and if no route is
 * left the connection is refused before any session starts.
 *
 * <p>
 * <b>The client's {@code _meta}.</b> What the application passes as
 * {@link AcpRouteRequest.Builder#sessionMeta session meta}, with its
 * {@link AcpRouteRequest.Builder#caller caller}, goes in {@code session/new} on every
 * route, merged with what the route sets for the portable options: keys only one side
 * sets are kept, nested objects merge key by key, and equal values are kept once. A key
 * both set to different values (for example {@code systemPrompt.append} on the Claude
 * Node adapter while {@code extraInstructions} is set) refuses that route with the key
 * named, rather than one side silently winning; set it through the portable options
 * instead. The caller is sent with each {@link AcpRouteConnection#prompt(String)} too.
 * For an application that is itself an ACP agent, build the request with an
 * {@code AcpForwarder}'s synchronous handlers and forward each upstream turn to
 * {@link AcpRouteConnection#client()}: the caller, the permission requests and their
 * answers, and cancellation then pass through as the forwarder describes.
 *
 * <pre>{@code
 * try (var claude = AcpRoutes.connect(AcpRouteRequest.builder("claude")
 *         .routes(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER)
 *         .workingDirectory(workspace)
 *         .options(AcpSessionOptions.builder()
 *             .extraInstructions("You handle insurance claims.")
 *             .operatorSettings(false)
 *             .askBeforeActing(true)
 *             .build())
 *         .sessionUpdates(update -> forward(update))
 *         .permissions(request -> askAPerson(request))
 *         .build())) {
 *     claude.prompt("Summarise claim 42");
 * }
 * }</pre>
 */
public final class AcpRoutes {

	private AcpRoutes() {
	}

	/**
	 * Connect by the first route, in the request's order, that the CLI offers and that
	 * can honour every set option.
	 * @param request what to connect to and how
	 * @return a ready connection with one session
	 * @throws UnsupportedOperationException if no route can be taken, with each route's
	 * reason
	 */
	public static AcpRouteConnection connect(AcpRouteRequest request) {
		var reasons = new ArrayList<String>();
		for (AcpRoute route : request.routes()) {
			if (!request.cli().offers(route)) {
				reasons.add(route + ": not offered for " + request.cli().name());
				continue;
			}
			var backend = request.backends().get(request.cli().name());
			var refusal = AcpNormalization.refusal(request.cli(), route, request.options(), backend);
			if (refusal.isPresent()) {
				reasons.add(route + ": " + refusal.get());
				continue;
			}
			var form = AcpNormalization.form(request.cli(), route, request.options());
			var meta = AcpNormalization.merge(form.meta(), request.clientSessionMeta());
			if (!meta.conflicts().isEmpty()) {
				reasons.add(route + ": the session _meta sets " + meta.conflicts()
						+ ", which this route sets from the portable options");
				continue;
			}
			return open(request, route, backend, new AcpNormalization.SessionForm(meta.meta(), form.mode()));
		}
		throw new UnsupportedOperationException("No route to " + request.cli().name() + ": " + reasons);
	}

	private static AcpRouteConnection open(AcpRouteRequest request, AcpRoute route, AcpBackend backend,
			AcpNormalization.SessionForm form) {
		AutoCloseable adapter = null;
		AcpClientTransport transport;
		if (route == AcpRoute.JAVA_ADAPTER) {
			var pair = InMemoryTransportPair.create();
			adapter = AgentClientAcpAgent.start(backend, pair.agentTransport());
			transport = pair.clientTransport();
		}
		else {
			List<String> command = request.cli().commands().get(route);
			transport = new StdioAcpClientTransport(
					AgentParameters.builder(command.get(0)).args(command.subList(1, command.size())).build());
		}
		var spec = AcpClient.sync(transport)
			.requestTimeout(request.requestTimeout())
			.sessionUpdateHandler(request.sessionUpdates())
			.requestPermissionHandler(
					permission -> request.permissions().apply(AcpNormalization.namedTool(permission)));
		if (request.identityCapture() != null)
			spec = spec.identityCapture(request.identityCapture());
		AcpSyncClient client = spec.build();
		try {
			client.initialize();
			String sessionId = client
				.newSession(new AcpSchema.NewSessionRequest(request.workingDirectory().toString(), List.of(), null,
						form.meta().isEmpty() ? null : form.meta()))
				.sessionId();
			form.mode()
				.ifPresent(mode -> client.setSessionMode(new AcpSchema.SetSessionModeRequest(sessionId, mode, null)));
			return new AcpRouteConnection(request.cli(), route, client, sessionId, adapter, request.caller());
		}
		catch (RuntimeException ex) {
			client.close();
			closeQuietly(adapter, ex);
			throw ex;
		}
	}

	private static void closeQuietly(AutoCloseable adapter, RuntimeException failure) {
		if (adapter == null)
			return;
		try {
			adapter.close();
		}
		catch (Exception ex) {
			failure.addSuppressed(ex);
		}
	}

}
