/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.List;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.client.CancellationSignal;
import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * A ready ACP connection to a CLI: an initialized client and one session started with the
 * portable options in this route's form. Close it to end the session and stop whatever
 * the route started.
 */
public final class AcpRouteConnection implements AutoCloseable {

	private final AcpCli cli;

	private final AcpRoute route;

	private final AcpSyncClient client;

	private final String sessionId;

	private final AutoCloseable adapter;

	private final AcpCaller caller;

	AcpRouteConnection(AcpCli cli, AcpRoute route, AcpSyncClient client, String sessionId, AutoCloseable adapter,
			AcpCaller caller) {
		this.cli = cli;
		this.route = route;
		this.client = client;
		this.sessionId = sessionId;
		this.adapter = adapter;
		this.caller = caller;
	}

	/** The CLI. */
	public AcpCli cli() {
		return this.cli;
	}

	/** The route the connection took. */
	public AcpRoute route() {
		return this.route;
	}

	/** The initialized ACP client, for anything beyond {@link #prompt(String)}. */
	public AcpSyncClient client() {
		return this.client;
	}

	/** The session started for this connection. */
	public String sessionId() {
		return this.sessionId;
	}

	/**
	 * Send one text prompt to the session, for the request's caller if it named one, and
	 * wait for its turn to end. Updates and permission requests go to the handlers in the
	 * request.
	 * @param text the prompt
	 * @return the turn's response
	 */
	public AcpSchema.PromptResponse prompt(String text) {
		return prompt(text, this.caller, new CancellationSignal());
	}

	/**
	 * Send one text prompt to the session for a caller, and wait for its turn to end.
	 * Calling {@code stop.cancel()} from another thread sends {@code session/cancel}; the
	 * turn then normally ends with stop reason {@code cancelled}.
	 * @param text the prompt
	 * @param caller whom the turn is for, or null for none
	 * @param stop cancels the turn
	 * @return the turn's response
	 */
	public AcpSchema.PromptResponse prompt(String text, AcpCaller caller, CancellationSignal stop) {
		var meta = caller == null ? null : caller.addToMeta(null);
		return this.client
			.prompt(new AcpSchema.PromptRequest(this.sessionId, List.of(new AcpSchema.TextContent(text)), meta), stop);
	}

	/** Cancel the session's turn in progress with {@code session/cancel}. */
	public void cancel() {
		this.client.cancel(new AcpSchema.CancelNotification(this.sessionId));
	}

	@Override
	public void close() {
		RuntimeException failure = null;
		try {
			this.client.closeGracefully();
		}
		catch (RuntimeException ex) {
			failure = ex;
		}
		if (this.adapter != null) {
			try {
				this.adapter.close();
			}
			catch (Exception ex) {
				var adapterFailure = new IllegalStateException("Java ACP adapter did not close", ex);
				if (failure == null)
					failure = adapterFailure;
				else
					failure.addSuppressed(adapterFailure);
			}
		}
		if (failure != null)
			throw failure;
	}

}
