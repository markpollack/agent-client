/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalDecision;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalRequest;
import io.github.markpollack.agents.codexsdk.appserver.AppServerFileChange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a Codex permission request shows the ACP client on the Java adapter route: the
 * file changes as ACP diffs and locations, and the raw input as plain values that any
 * JSON mapper writes faithfully. Found by the ACP claims desk's route probes: an
 * {@code apply_patch} request carried no content and no locations, and its raw input
 * reached a Jackson 3 client as a Jackson 2 node's bean properties.
 */
class CodexPermissionContentTest {

	private static final ObjectMapper JACKSON2 = new ObjectMapper();

	@TempDir
	Path workspace;

	private final FakeBackend backend = new FakeBackend();

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	/**
	 * Sends one Codex approval request through the Java adapter and returns what the
	 * client saw.
	 */
	private AcpSchema.ToolCallUpdate ask(AppServerApprovalRequest request) {
		this.backend.asking = asker -> CodexAcpBackend.decide(asker, request,
				this.workspace) == AppServerApprovalDecision.ACCEPT;
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder("claude")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.backend(this.backend)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.permissions(permission -> {
				this.asked.add(permission);
				return new AcpSchema.RequestPermissionResponse(
						new AcpSchema.PermissionSelected("selected", "allow", null), null);
			})
			.build())) {
			connection.prompt("edit");
		}
		assertThat(this.asked).hasSize(1);
		return this.asked.get(0).toolCall();
	}

	private static AppServerApprovalRequest fileChange(ObjectNode params, List<AppServerFileChange> changes) {
		return new AppServerApprovalRequest(AppServerApprovalRequest.Kind.FILE_CHANGE,
				"item/fileChange/requestApproval", "t", "u", "p1", Optional.empty(), Optional.empty(), Optional.empty(),
				params, changes);
	}

	private static ObjectNode v2Params() {
		return JACKSON2.createObjectNode()
			.put("threadId", "t")
			.put("turnId", "u")
			.put("itemId", "p1")
			.putNull("reason");
	}

	@Test
	void anUpdateAndANewFileBecomeAcpDiffsWithLocations() throws Exception {
		Path notes = Files.writeString(this.workspace.resolve("notes.md"), "first line\nold line\nthird line\n");
		var request = fileChange(v2Params(),
				List.of(new AppServerFileChange(notes.toString(), AppServerFileChange.Type.UPDATE,
						"@@ -1,3 +1,3 @@\n first line\n-old line\n+new line\n third line\n", Optional.empty()),
						new AppServerFileChange("draft.md", AppServerFileChange.Type.ADD,
								"Draft decision: probe.\nPayable: 100\n", Optional.empty())));

		var toolCall = ask(request);

		String draft = this.workspace.resolve("draft.md").toString();
		assertThat(toolCall.name()).isEqualTo("apply_patch");
		assertThat(toolCall.kind()).isEqualTo(AcpSchema.ToolKind.EDIT);
		assertThat(toolCall.content()).containsExactly(
				new AcpSchema.ToolCallDiff("diff", notes.toString(), "first line\nold line\nthird line\n",
						"first line\nnew line\nthird line\n"),
				new AcpSchema.ToolCallDiff("diff", draft, null, "Draft decision: probe.\nPayable: 100\n"));
		assertThat(toolCall.locations()).extracting(AcpSchema.ToolCallLocation::path)
			.containsExactly(notes.toString(), draft);
		assertThat(toolCall.rawInput()).isInstanceOf(Map.class);
		@SuppressWarnings("unchecked")
		var raw = (Map<String, Object>) toolCall.rawInput();
		assertThat(raw).containsEntry("itemId", "p1").containsKey("changes");
		assertThat(raw.get("changes")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
			.first()
			.isEqualTo(Map.of("path", notes.toString(), "type", "update", "diff",
					"@@ -1,3 +1,3 @@\n first line\n-old line\n+new line\n third line\n"));
		assertThat(Files.readString(notes)).as("asking changes nothing")
			.isEqualTo("first line\nold line\nthird line\n");
	}

	@Test
	void aDeleteAMoveAndADiffThatDoesNotApply() throws Exception {
		Path gone = Files.writeString(this.workspace.resolve("gone.md"), "bye\n");
		Files.writeString(this.workspace.resolve("moved.md"), "something else\n");
		var request = fileChange(v2Params(), List.of(
				new AppServerFileChange(gone.toString(), AppServerFileChange.Type.DELETE, "bye\n", Optional.empty()),
				new AppServerFileChange("moved.md", AppServerFileChange.Type.UPDATE, "@@ -1 +1 @@\n-a\n+b\n",
						Optional.of("new.md")),
				new AppServerFileChange("missing.md", AppServerFileChange.Type.DELETE, "was here\n",
						Optional.empty())));

		var toolCall = ask(request);

		assertThat(toolCall.content()).hasSize(3);
		assertThat(toolCall.content().get(0))
			.isEqualTo(new AcpSchema.ToolCallDiff("diff", gone.toString(), "bye\n", ""));
		assertThat(toolCall.content().get(1)).isInstanceOfSatisfying(AcpSchema.ToolCallContentBlock.class,
				block -> assertThat(block.content()).isEqualTo(new AcpSchema.TextContent("@@ -1 +1 @@\n-a\n+b\n")));
		assertThat(toolCall.content().get(2)).isEqualTo(
				new AcpSchema.ToolCallDiff("diff", this.workspace.resolve("missing.md").toString(), "was here\n", ""));
		assertThat(toolCall.locations()).extracting(AcpSchema.ToolCallLocation::path)
			.containsExactly(gone.toString(), this.workspace.resolve("moved.md").toString(),
					this.workspace.resolve("new.md").toString(), this.workspace.resolve("missing.md").toString());
	}

	/**
	 * Codex's {@code *** Add File} overwrites a file that exists, and the request says
	 * {@code add} with the whole new content (captured live, codex-cli 0.166.0: the
	 * claims desk's draft rewritten after a decline). The diff's old text is the file on
	 * disk, not null, which would claim a new file.
	 */
	@Test
	void anAddOverAnExistingFileIsADiffFromWhatTheFileHoldsNow() throws Exception {
		Path draft = Files.writeString(this.workspace.resolve("decision-draft.md"),
				"Decision: pending\nPayable: 100\n");
		var request = fileChange(v2Params(), List.of(new AppServerFileChange(draft.toString(),
				AppServerFileChange.Type.ADD, "Decision: final\nPayable: 200\n", Optional.empty())));

		var toolCall = ask(request);

		assertThat(toolCall.content()).containsExactly(new AcpSchema.ToolCallDiff("diff", draft.toString(),
				"Decision: pending\nPayable: 100\n", "Decision: final\nPayable: 200\n"));
		assertThat(Files.readString(draft)).as("asking changes nothing").isEqualTo("Decision: pending\nPayable: 100\n");
	}

	@Test
	void aCommandRequestCarriesItsCommandAsPlainValues() {
		ObjectNode params = JACKSON2.createObjectNode().put("threadId", "t").put("itemId", "c1");
		params.putArray("command").add("/bin/bash").add("-lc").add("ls");
		var request = new AppServerApprovalRequest(AppServerApprovalRequest.Kind.COMMAND,
				"item/commandExecution/requestApproval", "t", "u", "c1", Optional.of("/bin/bash -lc ls"),
				Optional.empty(), Optional.empty(), params);

		var toolCall = ask(request);

		assertThat(toolCall.name()).isEqualTo("shell");
		assertThat(toolCall.title()).isEqualTo("/bin/bash -lc ls");
		assertThat(toolCall.content()).isNull();
		assertThat(toolCall.rawInput())
			.isEqualTo(Map.of("threadId", "t", "itemId", "c1", "command", List.of("/bin/bash", "-lc", "ls")));
	}

	@Test
	void aJackson3MapperWritesTheRawInputAsCodexSentIt() {
		var request = fileChange(v2Params(), List
			.of(new AppServerFileChange("draft.md", AppServerFileChange.Type.ADD, "Draft\n", Optional.empty())));
		var mapper = JsonMapper.builder().build();

		String fixed = mapper.writeValueAsString(CodexChanges.rawInput(request, this.workspace));
		assertThat(fixed).contains("\"itemId\":\"p1\"").contains("\"changes\"").doesNotContain("nodeType");

		// The defect: the Jackson 2 node itself, written by Jackson 3, is its bean
		// properties.
		String broken = mapper.writeValueAsString(request.params());
		assertThat(broken).contains("nodeType").doesNotContain("\"itemId\"");
	}

	@Test
	void aRequestWithoutChangesHasNoContentOrLocations() {
		var request = fileChange(v2Params(), List.of());
		assertThat(CodexChanges.content(request, this.workspace)).isNull();
		assertThat(CodexChanges.locations(request, this.workspace)).isNull();
		assertThat(CodexChanges.rawInput(request, this.workspace)).doesNotContainKey("changes");
	}

}
