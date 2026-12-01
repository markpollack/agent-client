/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalRequest;
import io.github.markpollack.agents.codexsdk.appserver.AppServerFileChange;

/**
 * What a Codex approval request shows the ACP client: the file changes as ACP diffs and
 * locations, and the request's input as plain Java values.
 *
 * <p>
 * Codex describes a change, not its result, so the diff is worked out here, before the
 * change is applied:
 * <ul>
 * <li>an added file: the new text is the content Codex will write, and the old text is
 * none, or the file as it is on disk when it exists, since Codex's {@code *** Add File}
 * overwrites it;</li>
 * <li>a deleted file: the old text is the file as it is on disk (else the content Codex
 * gave), and the new text is empty;</li>
 * <li>an updated file: the old text is the file as it is on disk, and the new text is
 * Codex's unified diff applied to it.</li>
 * </ul>
 * When an update cannot be applied to the file on disk (it is missing, unreadable, or
 * does not match the diff's context), the content is the unified diff as text instead of
 * a diff, so the client still sees what is about to change. Paths are made absolute
 * against the session's working directory.
 */
final class CodexChanges {

	private CodexChanges() {
	}

	/** The ACP content for a request: one diff (or the unified diff as text) per file. */
	static List<AcpSchema.ToolCallContent> content(AppServerApprovalRequest request, Path directory) {
		List<AcpSchema.ToolCallContent> content = new ArrayList<>();
		for (AppServerFileChange change : request.changes())
			content.add(diff(change, absolute(change.path(), directory)));
		return content.isEmpty() ? null : content;
	}

	/** The files a request touches, a moved file's new path included. */
	static List<AcpSchema.ToolCallLocation> locations(AppServerApprovalRequest request, Path directory) {
		List<AcpSchema.ToolCallLocation> locations = new ArrayList<>();
		for (AppServerFileChange change : request.changes()) {
			locations.add(new AcpSchema.ToolCallLocation(absolute(change.path(), directory).toString(), null));
			change.movePath()
				.ifPresent(moved -> locations
					.add(new AcpSchema.ToolCallLocation(absolute(moved, directory).toString(), null)));
		}
		return locations.isEmpty() ? null : locations;
	}

	/**
	 * The request's input as plain maps, lists and strings: Codex's parameters, the
	 * command of a command request, and the changes of a file-change request.
	 */
	static Map<String, Object> rawInput(AppServerApprovalRequest request, Path directory) {
		Map<String, Object> input = request.plainParams();
		request.command().ifPresent(command -> input.putIfAbsent("command", command));
		if (!request.changes().isEmpty()) {
			List<Map<String, Object>> changes = new ArrayList<>();
			for (AppServerFileChange change : request.changes()) {
				Map<String, Object> entry = new LinkedHashMap<>();
				entry.put("path", absolute(change.path(), directory).toString());
				entry.put("type", change.type().name().toLowerCase(Locale.ROOT));
				entry.put("diff", change.diff());
				change.movePath().ifPresent(moved -> entry.put("movePath", absolute(moved, directory).toString()));
				changes.add(entry);
			}
			input.put("changes", changes);
		}
		return input;
	}

	private static AcpSchema.ToolCallContent diff(AppServerFileChange change, Path path) {
		String file = path.toString();
		return switch (change.type()) {
			case ADD -> new AcpSchema.ToolCallDiff("diff", file, read(path).orElse(null), change.diff());
			case DELETE -> new AcpSchema.ToolCallDiff("diff", file, read(path).orElse(change.diff()), "");
			case UPDATE -> update(change, path);
		};
	}

	private static AcpSchema.ToolCallContent update(AppServerFileChange change, Path path) {
		var old = read(path);
		if (old.isPresent()) {
			try {
				return new AcpSchema.ToolCallDiff("diff", path.toString(), old.get(),
						UnifiedDiffs.apply(old.get(), change.diff()));
			}
			catch (IllegalArgumentException ex) {
				// Fall through: show the diff itself.
			}
		}
		return new AcpSchema.ToolCallContentBlock("content", new AcpSchema.TextContent(change.diff()));
	}

	private static Optional<String> read(Path path) {
		try {
			return Files.isRegularFile(path) ? Optional.of(Files.readString(path, StandardCharsets.UTF_8))
					: Optional.empty();
		}
		catch (IOException | RuntimeException ex) {
			return Optional.empty();
		}
	}

	private static Path absolute(String path, Path directory) {
		Path given = Path.of(path);
		return (given.isAbsolute() ? given : directory.resolve(given)).normalize();
	}

}
