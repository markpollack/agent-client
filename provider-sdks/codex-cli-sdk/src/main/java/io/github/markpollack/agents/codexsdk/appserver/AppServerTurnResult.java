/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * How a turn ended, from its {@code turn/completed} notification.
 *
 * @param threadId the thread
 * @param turnId the turn
 * @param status {@code completed}, {@code interrupted} or {@code failed}
 * @param finalText the final agent message, or the last agent message when none was
 * marked final; empty when the agent said nothing
 * @param error the turn's error message, when it failed or was interrupted with one
 * @param items the items that completed during the turn, in order
 * @param tokenUsage the thread's last reported token usage for this turn, when reported
 * @param approvals how many approval requests the turn raised
 */
public record AppServerTurnResult(String threadId, String turnId, String status, String finalText,
		Optional<String> error, List<JsonNode> items, Optional<JsonNode> tokenUsage, int approvals) {

	public AppServerTurnResult {
		items = List.copyOf(items);
	}

	/** Whether the turn completed normally. */
	public boolean completed() {
		return "completed".equals(this.status);
	}

}
