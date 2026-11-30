/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.Optional;

import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.model.AgentOptions;

/**
 * What the Java ACP adapter serves for one CLI: an Agent Client provider per session,
 * with the session's portable options mapped onto it and its permission requests sent to
 * the ACP client.
 */
public interface AcpBackend {

	/** The CLI this backend serves, such as {@code claude}. */
	String name();

	/**
	 * Why this backend cannot honour the options, if it cannot.
	 * @param options the portable options
	 * @return the reason, or empty when every set option can be honoured
	 */
	Optional<String> refusal(AcpSessionOptions options);

	/**
	 * A provider for one ACP session.
	 * @param directory the session's working directory
	 * @param options the session's portable options
	 * @param asker sends permission requests to the session's ACP client
	 * @return the provider
	 */
	AgentExecutionProvider provider(Path directory, AcpSessionOptions options, AcpPermissionAsker asker);

	/**
	 * The Agent Client options for one ACP session.
	 * @param directory the session's working directory
	 * @param options the session's portable options
	 * @return the options
	 */
	AgentOptions options(Path directory, AcpSessionOptions options);

}
