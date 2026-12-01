/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Collects one turn's notifications until {@code turn/completed}. */
final class AppServerTurnCollector {

	private static final Logger logger = LoggerFactory.getLogger(AppServerTurnCollector.class);

	private final String threadId;

	private final Consumer<AppServerEvent> events;

	final CompletableFuture<AppServerTurnResult> done = new CompletableFuture<>();

	private final List<JsonNode> items = new ArrayList<>();

	private final AtomicInteger approvals = new AtomicInteger();

	/** This turn's {@code fileChange} items by id, as last announced. */
	private final Map<String, JsonNode> fileChanges = new ConcurrentHashMap<>();

	volatile String turnId;

	private String finalText;

	private String lastText;

	private JsonNode usage;

	AppServerTurnCollector(String threadId, Consumer<AppServerEvent> events) {
		this.threadId = threadId;
		this.events = events;
	}

	void turnId(String id) {
		if (this.turnId == null)
			this.turnId = id;
	}

	void approvalAsked() {
		this.approvals.incrementAndGet();
	}

	/**
	 * A file-change approval completed with the changes of the item it names. The app
	 * server announces a {@code fileChange} item on {@code item/started} before it asks
	 * about it, and notifications are handled in order before a request is answered.
	 */
	AppServerApprovalRequest withChanges(AppServerApprovalRequest request) {
		if (request.kind() != AppServerApprovalRequest.Kind.FILE_CHANGE || !request.changes().isEmpty())
			return request;
		JsonNode item = this.fileChanges.get(request.itemId());
		return item == null ? request : request.withChanges(AppServerFileChange.fromItem(item));
	}

	synchronized void accept(AppServerEvent event) {
		if (this.turnId != null && event.turnId().isPresent() && !event.turnId().get().equals(this.turnId))
			return;
		try {
			this.events.accept(event);
		}
		catch (RuntimeException ex) {
			logger.debug("Turn event observer failed: {}", ex.getMessage());
		}
		JsonNode params = event.params();
		rememberFileChange(event.method(), params.path("item"));
		switch (event.method()) {
			case AppServerProtocol.ITEM_COMPLETED -> item(params.path("item"));
			case AppServerProtocol.TOKEN_USAGE -> this.usage = params.path("tokenUsage");
			case AppServerProtocol.TURN_COMPLETED -> complete(params.path("turn"));
			default -> {
			}
		}
	}

	private void rememberFileChange(String method, JsonNode item) {
		boolean itemEvent = AppServerProtocol.ITEM_STARTED.equals(method)
				|| AppServerProtocol.ITEM_COMPLETED.equals(method);
		if (itemEvent && "fileChange".equals(item.path("type").asText()) && item.hasNonNull("id"))
			this.fileChanges.put(item.path("id").asText(), item);
	}

	private void item(JsonNode item) {
		this.items.add(item);
		if ("agentMessage".equals(item.path("type").asText())) {
			String text = item.path("text").asText("");
			this.lastText = text;
			if ("final_answer".equals(item.path("phase").asText()))
				this.finalText = text;
		}
	}

	private void complete(JsonNode turn) {
		turnId(turn.path("id").asText(null));
		String message = turn.path("error").path("message").asText(null);
		String text = this.finalText != null ? this.finalText : this.lastText == null ? "" : this.lastText;
		this.done.complete(new AppServerTurnResult(this.threadId, this.turnId, turn.path("status").asText("failed"),
				text, Optional.ofNullable(message), this.items, Optional.ofNullable(this.usage), this.approvals.get()));
	}

}
