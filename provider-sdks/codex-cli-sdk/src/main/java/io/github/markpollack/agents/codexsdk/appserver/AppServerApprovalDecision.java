/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

/**
 * A caller's answer to a Codex approval request. Each value has its wire form for the v2
 * approval methods and for the legacy v1 ones.
 */
public enum AppServerApprovalDecision {

	/** Run this one action. */
	ACCEPT("accept", "approved"),

	/** Run this action and similar ones for the rest of the session without asking. */
	ACCEPT_FOR_SESSION("acceptForSession", "approved_for_session"),

	/** Do not run it; the agent continues the turn. */
	DECLINE("decline", "denied"),

	/** Do not run it, and interrupt the turn. */
	CANCEL("cancel", "abort");

	private final String wire;

	private final String legacyWire;

	AppServerApprovalDecision(String wire, String legacyWire) {
		this.wire = wire;
		this.legacyWire = legacyWire;
	}

	/** The v2 {@code decision} value. */
	public String wire() {
		return this.wire;
	}

	/**
	 * The legacy v1 {@code ReviewDecision} value. A legacy decline is written as an
	 * object carrying its reason, not as this string.
	 */
	public String legacyWire() {
		return this.legacyWire;
	}

	/** Whether the action may run. */
	public boolean allows() {
		return this == ACCEPT || this == ACCEPT_FOR_SESSION;
	}

}
