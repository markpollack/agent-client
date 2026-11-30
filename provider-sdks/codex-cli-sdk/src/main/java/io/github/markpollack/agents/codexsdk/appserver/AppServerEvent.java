/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One notification from the app server, as it arrived.
 *
 * @param method the notification method, such as {@code item/completed}
 * @param threadId the thread it names, when it names one
 * @param turnId the turn it names, when it names one
 * @param params the original parameters
 */
public record AppServerEvent(String method, Optional<String> threadId, Optional<String> turnId, JsonNode params) {

	/** The item type of an {@code item/started} or {@code item/completed} event. */
	public Optional<String> itemType() {
		JsonNode type = this.params.path("item").path("type");
		return type.isTextual() ? Optional.of(type.asText()) : Optional.empty();
	}

}
