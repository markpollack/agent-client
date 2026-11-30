/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.List;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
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

	AcpRouteConnection(AcpCli cli, AcpRoute route, AcpSyncClient client, String sessionId, AutoCloseable adapter) {
		this.cli = cli;
		this.route = route;
		this.client = client;
		this.sessionId = sessionId;
		this.adapter = adapter;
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
	 * Send one text prompt to the session and wait for its turn to end. Updates and
	 * permission requests go to the handlers in the request.
	 * @param text the prompt
	 * @return the turn's response
	 */
	public AcpSchema.PromptResponse prompt(String text) {
		return this.client
			.prompt(new AcpSchema.PromptRequest(this.sessionId, List.of(new AcpSchema.TextContent(text)), null));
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
