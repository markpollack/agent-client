/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

/**
 * Answers Codex's approval requests, the app-server counterpart of a pre-tool-use hook.
 * Called on its own virtual thread, so it may block while a person decides; the turn
 * waits. An exception or a null answer declines the action.
 */
@FunctionalInterface
public interface AppServerApprovalHandler {

	/** Declines every request. The default when no handler is configured. */
	AppServerApprovalHandler DECLINE_ALL = request -> AppServerApprovalDecision.DECLINE;

	/**
	 * Decide one request.
	 * @param request what Codex asks to do
	 * @return the decision
	 */
	AppServerApprovalDecision decide(AppServerApprovalRequest request);

}
