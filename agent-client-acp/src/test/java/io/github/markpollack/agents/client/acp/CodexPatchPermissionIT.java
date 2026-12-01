/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Codex on the Java adapter route asks before it applies a patch, and the request shows
 * what is about to be written: an ACP diff and a location per file, and the raw input as
 * plain values. Live, on the existing Codex login.
 */
class CodexPatchPermissionIT {

	@TempDir
	Path workspace;

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	@Test
	void anApplyPatchRequestCarriesTheDiffOfEachFile() throws Exception {
		Path notes = Files.writeString(this.workspace.resolve("notes.md"), "first line\nold line\nthird line\n");
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder("codex")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.permissions(request -> {
				this.asked.add(request);
				return allow(request);
			})
			.build())) {
			connection
				.prompt("Use the apply_patch tool for every file change, never shell commands. In notes.md, change "
						+ "the line 'old line' to 'new line'. Then create draft.md containing exactly two lines: "
						+ "'Draft decision: probe.' and 'Payable: 100'.");
		}
		String draft = this.workspace.resolve("draft.md").toString();
		var patches = this.asked.stream()
			.map(AcpSchema.RequestPermissionRequest::toolCall)
			.filter(toolCall -> "apply_patch".equals(toolCall.name()))
			.toList();
		assertThat(patches).isNotEmpty().allSatisfy(toolCall -> {
			assertThat(toolCall.kind()).isEqualTo(AcpSchema.ToolKind.EDIT);
			assertThat(toolCall.content()).isNotEmpty();
			assertThat(toolCall.locations()).isNotEmpty();
			assertThat(toolCall.rawInput()).isInstanceOf(Map.class);
			@SuppressWarnings("unchecked")
			var raw = (Map<String, Object>) toolCall.rawInput();
			assertThat(raw).containsKey("changes").doesNotContainKey("nodeType");
		});
		var diffs = patches.stream()
			.flatMap(toolCall -> toolCall.content().stream())
			.filter(AcpSchema.ToolCallDiff.class::isInstance)
			.map(AcpSchema.ToolCallDiff.class::cast)
			.toList();
		assertThat(diffs).anySatisfy(diff -> {
			assertThat(diff.path()).isEqualTo(notes.toString());
			assertThat(diff.oldText()).isEqualTo("first line\nold line\nthird line\n");
			assertThat(diff.newText()).isEqualTo("first line\nnew line\nthird line\n");
		});
		assertThat(diffs).anySatisfy(diff -> {
			assertThat(diff.path()).isEqualTo(draft);
			assertThat(diff.oldText()).isNull();
			assertThat(diff.newText()).contains("Draft decision: probe.").contains("Payable: 100");
		});
		assertThat(Files.readString(notes)).contains("new line");
		assertThat(Path.of(draft)).exists();
	}

	/**
	 * Codex's {@code *** Add File} over a file that exists overwrites it, and Codex asks
	 * with an {@code add}. The client sees a diff from what the file holds now, not a new
	 * file. Found by the claims desk: its rule refuses a "new file" diff for a file that
	 * exists.
	 */
	@Test
	void anAddFileOverAnExistingFileIsADiffFromItsCurrentText() throws Exception {
		Path draft = Files.writeString(this.workspace.resolve("decision-draft.md"),
				"Decision: pending\nPayable: 100\n");
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder("codex")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.permissions(request -> {
				this.asked.add(request);
				return allow(request);
			})
			.build())) {
			connection.prompt("Use the apply_patch tool, never shell commands. Replace the whole content of "
					+ "decision-draft.md with exactly two lines, 'Decision: final' and 'Payable: 200', using a single "
					+ "apply_patch whose only hunk is '*** Add File: decision-draft.md' (Add File overwrites an "
					+ "existing file).");
		}
		var patches = this.asked.stream()
			.map(AcpSchema.RequestPermissionRequest::toolCall)
			.filter(toolCall -> "apply_patch".equals(toolCall.name()))
			.toList();
		System.out.println("add over existing: changes="
				+ patches.stream().map(toolCall -> ((Map<?, ?>) toolCall.rawInput()).get("changes")).toList());
		assertThat(patches).hasSize(1);
		assertThat(patches.get(0).content()).containsExactly(new AcpSchema.ToolCallDiff("diff", draft.toString(),
				"Decision: pending\nPayable: 100\n", "Decision: final\nPayable: 200\n"));
		assertThat(Files.readString(draft)).isEqualTo("Decision: final\nPayable: 200\n");
	}

	private static AcpSchema.RequestPermissionResponse allow(AcpSchema.RequestPermissionRequest request) {
		return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected("selected",
				request.options()
					.stream()
					.filter(option -> option.kind() == AcpSchema.PermissionOptionKind.ALLOW_ONCE)
					.findFirst()
					.orElseThrow()
					.optionId(),
				null), null);
	}

}
