/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

/** The app server failed, refused a request or went away. */
public class AppServerException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public AppServerException(String message) {
		super(message);
	}

	public AppServerException(String message, Throwable cause) {
		super(message, cause);
	}

}
