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
 * acting turns auto-approve off and registers a pre-tool-use hook that asks the ACP
 * client and allows or denies the tool on its answer. As in Claude Code's default mode,
 * read-only tools (Read, Glob, Grep, LS) inside the working directory are not asked
 * about.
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
			builder.preToolUse(".*", input -> decide(asker, input, directory));
		return builder.build();
	}

	static HookOutput decide(AcpPermissionAsker asker, HookInput input, Path directory) {
		if (!(input instanceof HookInput.PreToolUseInput tool))
			return HookOutput.allow();
		boolean allowed = readsInsideWorkingDirectory(tool.toolName(), tool.toolInput(), directory)
				|| asker.ask(tool.toolName(), tool.toolName(), kind(tool.toolName()), tool.toolInput());
		return HookOutput.builder()
			.hookSpecificOutput(allowed ? HookOutput.HookSpecificOutput.preToolUseAllow()
					: HookOutput.HookSpecificOutput.preToolUseDeny("Declined by the ACP client"))
			.build();
	}

	/** The read-only tools and the input field naming what they read. */
	private static final Map<String, String> READ_ONLY = Map.of("Read", "file_path", "Glob", "path", "Grep", "path",
			"LS", "path");

	/**
	 * Ask before acting, as Claude Code's default mode does: a read-only tool (Read,
	 * Glob, Grep, LS) inside the session's working directory runs without asking, the way
	 * the official Node adapter's {@code default} mode behaves. A read outside it, and
	 * every other tool, is asked about. A search with no path searches the working
	 * directory.
	 */
	static boolean readsInsideWorkingDirectory(String toolName, Map<String, Object> input, Path directory) {
		String field = READ_ONLY.get(toolName);
		if (field == null)
			return false;
		Object target = input == null ? null : input.get(field);
		if (target != null && !(target instanceof String))
			return false;
		Path root = directory.toAbsolutePath().normalize();
		if (target == null || ((String) target).isBlank())
			return true;
		Path path = Path.of((String) target);
		return (path.isAbsolute() ? path : root.resolve(path)).normalize().startsWith(root);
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
