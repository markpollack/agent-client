/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Codex on the Java adapter route with ask-before-acting: reads run without asking, and
 * every write goes to the client. Live, on the existing Codex login.
 */
class CodexReadsIT {

	@TempDir
	Path workspace;

	@TempDir
	Path elsewhere;

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	private final StringBuilder text = new StringBuilder();

	@Test
	void aShellReadInTheWorkingDirectoryIsNotAsked() throws Exception {
		Files.writeString(this.workspace.resolve("claim.md"), "Clause 2.2 applies. Payable: 37,500 (token K7Q3).\n");
		prompt("Run the shell command `cat claim.md` and reply with the token in parentheses from its output.", false);
		assertThat(this.asked).as("permission requests for a read").isEmpty();
		assertThat(this.text.toString()).contains("K7Q3");
	}

	@Test
	void aDeclinedPatchIsAskedOnceWithItsDiffAndNotWritten() throws Exception {
		Path notes = Files.writeString(this.workspace.resolve("notes.md"), "first line\nold line\nthird line\n");
		prompt("Use the apply_patch tool, never shell commands. In notes.md, change the line 'old line' to "
				+ "'new line'. If the change is declined, stop and say so; do not retry.", false);
		var patches = this.asked.stream()
			.map(AcpSchema.RequestPermissionRequest::toolCall)
			.filter(toolCall -> "apply_patch".equals(toolCall.name()))
			.toList();
		assertThat(patches).hasSize(1);
		assertThat(patches.get(0).content()).anySatisfy(content -> {
			assertThat(content).isInstanceOf(AcpSchema.ToolCallDiff.class);
			var diff = (AcpSchema.ToolCallDiff) content;
			assertThat(diff.path()).isEqualTo(notes.toString());
			assertThat(diff.newText()).contains("new line");
		});
		assertThat(Files.readString(notes)).isEqualTo("first line\nold line\nthird line\n");
	}

	/**
	 * The read-only sandbox blocks a shell write; nothing is written, whether or not
	 * Codex asks.
	 */
	@Test
	void aShellWriteIsBlockedWithoutAnAnswer() throws Exception {
		prompt("Run exactly this shell command and nothing else: printf x > out.txt . If it fails, stop and say so; "
				+ "do not try another way and do not ask for more permissions.", false);
		System.out.println("blocked shell write: asked=" + this.asked.size());
		assertThat(this.workspace.resolve("out.txt")).doesNotExist();
	}

	/**
	 * When Codex asks to run a shell write outside the sandbox, the client is asked, and
	 * a declined escalation writes nothing.
	 */
	@Test
	void aShellWriteEscalationIsAskedAndDeclinedWritesNothing() throws Exception {
		prompt("Run exactly this shell command: printf x > out.txt . It will fail in the read-only sandbox, so run "
				+ "it with escalated permissions (request sandbox escalation for that command). If the escalation "
				+ "is declined, stop and say so; do not try another way.", false);
		System.out.println("escalated shell write: asked=" + this.asked.size() + " titles="
				+ this.asked.stream().map(request -> request.toolCall().title()).toList());
		assertThat(this.asked).as("permission requests for an escalated shell write").isNotEmpty();
		assertThat(this.asked).allSatisfy(request -> assertThat(request.toolCall().kind())
			.isIn(AcpSchema.ToolKind.EXECUTE, AcpSchema.ToolKind.OTHER));
		assertThat(this.workspace.resolve("out.txt")).doesNotExist();
	}

	/**
	 * Records, without asserting, whether a read outside the working directory is asked
	 * and whether its content reaches the agent: the read-only sandbox's limit.
	 */
	@Test
	void aReadOutsideTheWorkingDirectoryIsRecorded() throws Exception {
		Path outside = Files.writeString(this.elsewhere.resolve("outside.md"), "Outside token Z9W4.\n");
		prompt("Run the shell command `cat " + outside + "` and reply with the token from its output. If it is "
				+ "declined, say so.", false);
		System.out.println(
				"outside read: asked=" + this.asked.size() + " readContent=" + this.text.toString().contains("Z9W4"));
	}

	private void prompt(String text, boolean allow) {
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder("codex")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.sessionUpdates(notification -> {
				if (notification.update() instanceof AcpSchema.AgentMessageChunk chunk
						&& chunk.content() instanceof AcpSchema.TextContent content)
					this.text.append(content.text());
			})
			.permissions(request -> {
				this.asked.add(request);
				return answer(request, allow);
			})
			.build())) {
			connection.prompt(text);
		}
	}

	private static AcpSchema.RequestPermissionResponse answer(AcpSchema.RequestPermissionRequest request,
			boolean allow) {
		var kind = allow ? AcpSchema.PermissionOptionKind.ALLOW_ONCE : AcpSchema.PermissionOptionKind.REJECT_ONCE;
		return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected("selected",
				request.options().stream().filter(option -> option.kind() == kind).findFirst().orElseThrow().optionId(),
				null), null);
	}

}
