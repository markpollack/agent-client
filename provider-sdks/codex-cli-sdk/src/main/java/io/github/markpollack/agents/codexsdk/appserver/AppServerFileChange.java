/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One file a Codex patch is about to change, as Codex describes it.
 *
 * <p>
 * Codex sends the change, not the result: for an added file {@code diff} is the whole new
 * content, for a deleted file it is the content being removed, and for an updated file it
 * is a unified diff of hunks only ({@code @@ -1,3 +1,3 @@} and the lines under it,
 * without {@code ---}/{@code +++} headers).
 *
 * @param path the file, as Codex gave it (absolute on the app-server route)
 * @param type what happens to the file
 * @param diff the added content, the removed content, or the unified diff
 * @param movePath the new path when an update also moves the file
 */
public record AppServerFileChange(String path, Type type, String diff, Optional<String> movePath) {

	/** What a change does to its file. */
	public enum Type {

		/** A new file. */
		ADD,

		/** The file is removed. */
		DELETE,

		/** The file is edited, and possibly moved. */
		UPDATE

	}

	/**
	 * The changes of a v2 {@code fileChange} item: {@code changes[]} with {@code path},
	 * {@code kind.type}, {@code kind.move_path} and {@code diff}.
	 * @param item the item from {@code item/started} or {@code item/completed}
	 * @return its changes, in order; empty when the item has none
	 */
	public static List<AppServerFileChange> fromItem(JsonNode item) {
		List<AppServerFileChange> changes = new ArrayList<>();
		for (JsonNode change : item.path("changes")) {
			JsonNode kind = change.path("kind");
			changes.add(new AppServerFileChange(change.path("path").asText(), type(kind.path("type").asText()),
					change.path("diff").asText(""), text(kind, "move_path")));
		}
		return changes;
	}

	/**
	 * The changes of a legacy {@code applyPatchApproval}: {@code fileChanges} maps each
	 * path to {@code {type, content}} for an add or a delete, or
	 * {@code {type, unified_diff, move_path}} for an update.
	 * @param params the request's parameters
	 * @return its changes, in the order Codex listed them
	 */
	public static List<AppServerFileChange> fromLegacy(JsonNode params) {
		List<AppServerFileChange> changes = new ArrayList<>();
		Iterator<Map.Entry<String, JsonNode>> files = params.path("fileChanges").fields();
		while (files.hasNext()) {
			var file = files.next();
			JsonNode change = file.getValue();
			Type type = type(change.path("type").asText());
			String diff = type == Type.UPDATE ? change.path("unified_diff").asText("")
					: change.path("content").asText("");
			changes.add(new AppServerFileChange(file.getKey(), type, diff, text(change, "move_path")));
		}
		return changes;
	}

	private static Type type(String name) {
		return switch (name) {
			case "add" -> Type.ADD;
			case "delete" -> Type.DELETE;
			default -> Type.UPDATE;
		};
	}

	private static Optional<String> text(JsonNode node, String field) {
		JsonNode value = node.path(field);
		return value.isTextual() && !value.asText().isEmpty() ? Optional.of(value.asText()) : Optional.empty();
	}

}
