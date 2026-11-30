/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.client.DefaultAgentOptions;
import io.github.markpollack.agents.claude.SettingSource;
import io.github.markpollack.agents.client.claude.ClaudeClientProvider;
import io.github.markpollack.agents.model.AgentOptions;
import io.github.markpollack.claude.agent.sdk.types.control.HookInput;
import io.github.markpollack.claude.agent.sdk.types.control.HookOutput;

/**
 * Claude Code through the Java Claude SDK, one retained session per ACP session.
 *
 * <p>
 * Extra instructions are appended to the system prompt. Keeping the operator's settings
 * out passes {@code --setting-sources ""}: no user settings and no workspace
 * {@code CLAUDE.md}. Letting them in passes {@code user,project,local}. Asking before
 * acting turns auto-approve off and registers a pre-tool-use hook for every tool that
 * asks the ACP client and allows or denies the tool on its answer.
 */
public final class ClaudeAcpBackend implements AcpBackend {

	private final String executable;

	/** Claude Code found on the PATH. */
	public ClaudeAcpBackend() {
		this(null);
	}

	/**
	 * @param executable the Claude Code executable, or null to find it on the PATH
	 */
	public ClaudeAcpBackend(String executable) {
		this.executable = executable;
	}

	@Override
	public String name() {
		return "claude";
	}

	@Override
	public Optional<String> refusal(AcpSessionOptions options) {
		return Optional.empty();
	}

	@Override
	public AgentExecutionProvider provider(Path directory, AcpSessionOptions options, AcpPermissionAsker asker) {
		var builder = ClaudeClientProvider.builder().workingDirectory(directory).claudePath(this.executable);
		if (options.operatorSettings() != null)
			builder.settingSources(options.operatorSettings()
					? List.of(SettingSource.USER, SettingSource.PROJECT, SettingSource.LOCAL) : List.of());
		if (Boolean.TRUE.equals(options.askBeforeActing()))
			builder.preToolUse(".*", input -> decide(asker, input));
		return builder.build();
	}

	private static HookOutput decide(AcpPermissionAsker asker, HookInput input) {
		if (!(input instanceof HookInput.PreToolUseInput tool))
			return HookOutput.allow();
		boolean allowed = asker.ask(tool.toolName(), tool.toolName(), kind(tool.toolName()), tool.toolInput());
		return HookOutput.builder()
			.hookSpecificOutput(allowed ? HookOutput.HookSpecificOutput.preToolUseAllow()
					: HookOutput.HookSpecificOutput.preToolUseDeny("Declined by the ACP client"))
			.build();
	}

	private static final Map<String, AcpSchema.ToolKind> KINDS = Map.ofEntries(
			Map.entry("Write", AcpSchema.ToolKind.EDIT), Map.entry("Edit", AcpSchema.ToolKind.EDIT),
			Map.entry("MultiEdit", AcpSchema.ToolKind.EDIT), Map.entry("NotebookEdit", AcpSchema.ToolKind.EDIT),
			Map.entry("Bash", AcpSchema.ToolKind.EXECUTE), Map.entry("BashOutput", AcpSchema.ToolKind.EXECUTE),
			Map.entry("KillShell", AcpSchema.ToolKind.EXECUTE), Map.entry("Read", AcpSchema.ToolKind.READ),
			Map.entry("Glob", AcpSchema.ToolKind.SEARCH), Map.entry("Grep", AcpSchema.ToolKind.SEARCH),
			Map.entry("LS", AcpSchema.ToolKind.SEARCH), Map.entry("WebFetch", AcpSchema.ToolKind.FETCH),
			Map.entry("WebSearch", AcpSchema.ToolKind.FETCH));

	static AcpSchema.ToolKind kind(String tool) {
		return KINDS.getOrDefault(tool, AcpSchema.ToolKind.OTHER);
	}

	@Override
	public AgentOptions options(Path directory, AcpSessionOptions options) {
		return DefaultAgentOptions.builder()
			.workingDirectory(directory.toString())
			.systemInstructions(options.extraInstructions())
			.autoApprove(!Boolean.TRUE.equals(options.askBeforeActing()))
			.build();
	}

}
