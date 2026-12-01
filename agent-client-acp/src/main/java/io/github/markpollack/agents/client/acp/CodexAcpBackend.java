/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.client.AgentExecutionProvider;
import io.github.markpollack.agents.client.DefaultAgentOptions;
import io.github.markpollack.agents.client.codex.CodexClientProvider;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalDecision;
import io.github.markpollack.agents.codexsdk.appserver.AppServerApprovalRequest;
import io.github.markpollack.agents.codexsdk.types.CodexRoute;
import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import io.github.markpollack.agents.model.AgentOptions;

/**
 * Codex through its app server, one thread per ACP session: in a workspace-write sandbox,
 * or a read-only one when asking before acting.
 *
 * <p>
 * Agent Client owns the Codex settings: the model, reasoning effort and executable come
 * from the {@link CodexSettings} this backend is given. Extra instructions become the
 * thread's developer instructions. Asking before acting turns auto-approve off and runs
 * the thread read-only with approval policy {@code on-request}: reads run without asking,
 * and each write escalates to a Codex approval request (command, file change,
 * permissions), which goes to the ACP client and is accepted or declined on its answer. A
 * file change shows an ACP diff and a location per file, and every request's raw input is
 * plain values (see {@link CodexChanges}).
 *
 * <p>
 * With {@code operatorSettings=false}, the operator's Codex configuration is kept out of
 * the thread as far as the app server allows: settings the app did not give fall back to
 * the account's defaults (model, effort, service tier), the operator's MCP servers are
 * disabled, and the apps and plugins features are off. The operator's global
 * {@code AGENTS.md} and exec-policy rules still apply; no per-thread setting turns them
 * off. The login (for example a ChatGPT sign-in) is unaffected.
 */
public final class CodexAcpBackend implements AcpBackend {

	private final String executable;

	private final CodexSettings codex;

	/** Codex found on the PATH, with Codex's own defaults. */
	public CodexAcpBackend() {
		this(CodexSettings.defaults());
	}

	/**
	 * @param executable the Codex executable
	 */
	public CodexAcpBackend(String executable) {
		this(new CodexSettings(null, null, Objects.requireNonNull(executable)));
	}

	/**
	 * Codex with Agent Client's Codex settings: model, reasoning effort and, when set,
	 * the executable.
	 * @param codex the Codex settings
	 */
	public CodexAcpBackend(CodexSettings codex) {
		this.codex = Objects.requireNonNull(codex);
		this.executable = codex.executable() != null ? codex.executable() : "codex";
	}

	@Override
	public String name() {
		return "codex";
	}

	@Override
	public Optional<String> refusal(AcpSessionOptions options) {
		return Optional.empty();
	}

	@Override
	public AgentExecutionProvider provider(Path directory, AcpSessionOptions options, AcpPermissionAsker asker) {
		return CodexClientProvider.builder()
			.route(CodexRoute.APP_SERVER)
			.codexPath(this.executable)
			.workingDirectory(directory)
			.sandbox(sandbox(options))
			.operatorSettings(!Boolean.FALSE.equals(options.operatorSettings()))
			.approvals(request -> decide(asker, request, directory), askOn(options))
			.build();
	}

	/**
	 * The sandbox a thread runs in. Asking before acting runs it read-only, so the
	 * operating system's sandbox, not a list of known-safe commands, guarantees that
	 * nothing is written without the client's answer: reads run without asking, and every
	 * write (a patch, or a shell command that would write) escalates to an approval.
	 * Otherwise workspace-write, as before.
	 */
	static SandboxMode sandbox(AcpSessionOptions options) {
		return asks(options) ? SandboxMode.READ_ONLY : SandboxMode.WORKSPACE_WRITE;
	}

	/**
	 * When Codex asks, if asking is on: {@code on-request}, so Codex asks when an action
	 * needs more than the read-only sandbox allows.
	 */
	static String askOn(AcpSessionOptions options) {
		return asks(options) ? "on-request" : "untrusted";
	}

	private static boolean asks(AcpSessionOptions options) {
		return Boolean.TRUE.equals(options.askBeforeActing());
	}

	/**
	 * Ask the ACP client about one Codex approval. A file change shows an ACP diff and a
	 * location per file; every request's raw input is plain maps, lists and strings, so a
	 * client's JSON mapper (Jackson 2 or 3) writes it as Codex sent it.
	 */
	static AppServerApprovalDecision decide(AcpPermissionAsker asker, AppServerApprovalRequest request,
			Path directory) {
		boolean allowed = asker
			.answer(request.toolName(), title(request), kind(request.kind()), CodexChanges.rawInput(request, directory),
					CodexChanges.content(request, directory), CodexChanges.locations(request, directory))
			.allowed();
		return allowed ? AppServerApprovalDecision.ACCEPT : AppServerApprovalDecision.DECLINE;
	}

	private static String title(AppServerApprovalRequest request) {
		return request.command().orElse(request.toolName());
	}

	static AcpSchema.ToolKind kind(AppServerApprovalRequest.Kind kind) {
		return switch (kind) {
			case COMMAND -> AcpSchema.ToolKind.EXECUTE;
			case FILE_CHANGE -> AcpSchema.ToolKind.EDIT;
			case PERMISSIONS -> AcpSchema.ToolKind.OTHER;
		};
	}

	@Override
	public AgentOptions options(Path directory, AcpSessionOptions options) {
		return DefaultAgentOptions.builder()
			.workingDirectory(directory.toString())
			.systemInstructions(options.extraInstructions())
			.autoApprove(!Boolean.TRUE.equals(options.askBeforeActing()))
			.model(this.codex.model())
			.effort(this.codex.reasoningEffort())
			.build();
	}

}
