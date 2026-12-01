/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.Map;

import io.github.markpollack.claude.agent.sdk.types.control.HookInput;
import io.github.markpollack.claude.agent.sdk.types.control.HookOutput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Asking before acting on the Claude Java route, as Claude Code's default mode does:
 * read-only tools inside the working directory run without asking. An asker with no turn
 * in progress refuses whatever it is asked, so a tool that reaches it is denied.
 */
class ClaudeReadOnlyToolsTest {

	@TempDir
	Path workspace;

	private HookOutput decide(String tool, Map<String, Object> input) {
		return ClaudeAcpBackend.decide(new AcpPermissionAsker("s"), new HookInput.PreToolUseInput("PreToolUse", "s",
				null, this.workspace.toString(), null, tool, "t1", input), this.workspace);
	}

	private static String decision(HookOutput output) {
		return output.hookSpecificOutput().permissionDecision();
	}

	@Test
	void readOnlyToolsInsideTheWorkingDirectoryAreNotAsked() {
		assertThat(decision(decide("Read", Map.of("file_path", this.workspace.resolve("claim.md").toString()))))
			.isEqualTo("allow");
		assertThat(decision(decide("Read", Map.of("file_path", "claim.md")))).isEqualTo("allow");
		assertThat(decision(decide("Glob", Map.of("pattern", "**/*.md")))).isEqualTo("allow");
		assertThat(decision(decide("Grep", Map.of("pattern", "x", "path", this.workspace.toString()))))
			.isEqualTo("allow");
		assertThat(decision(decide("LS", Map.of("path", "sub")))).isEqualTo("allow");
	}

	@Test
	void readsOutsideItAndEveryOtherToolAreAsked() {
		assertThat(decision(decide("Read", Map.of("file_path", "/etc/hostname")))).isEqualTo("deny");
		assertThat(decision(decide("Read", Map.of("file_path", "../outside.md")))).isEqualTo("deny");
		assertThat(decision(decide("Grep", Map.of("pattern", "x", "path", "/")))).isEqualTo("deny");
		assertThat(decision(decide("Write", Map.of("file_path", "claim.md", "content", "x")))).isEqualTo("deny");
		assertThat(decision(decide("Bash", Map.of("command", "cat claim.md")))).isEqualTo("deny");
		assertThat(ClaudeAcpBackend.readsInsideWorkingDirectory("Read", Map.of("file_path", 42), this.workspace))
			.isFalse();
		assertThat(ClaudeAcpBackend.readsInsideWorkingDirectory("Read", null, this.workspace)).isTrue();
	}

	@Test
	void otherHookEventsAreAllowed() {
		var output = ClaudeAcpBackend.decide(new AcpPermissionAsker("s"),
				new HookInput.PostToolUseInput("PostToolUse", "s", null, null, null, "Read", "t1", Map.of(), Map.of()),
				this.workspace);
		assertThat(output.hookSpecificOutput()).isNull();
	}

}
