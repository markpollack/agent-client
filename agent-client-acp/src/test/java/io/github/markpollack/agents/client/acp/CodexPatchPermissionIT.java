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
