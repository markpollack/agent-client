/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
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
 * Codex through its app server, one thread per ACP session, in a workspace-write sandbox.
 *
 * <p>
 * Extra instructions become the thread's developer instructions. The app server always
 * loads the operator's Codex configuration, so {@code operatorSettings=false} is refused.
 * Asking before acting turns auto-approve off; each Codex approval request (command, file
 * change, permissions) goes to the ACP client and is accepted or declined on its answer.
 */
public final class CodexAcpBackend implements AcpBackend {

	private final String executable;

	/** Codex found on the PATH. */
	public CodexAcpBackend() {
		this("codex");
	}

	/**
	 * @param executable the Codex executable
	 */
	public CodexAcpBackend(String executable) {
		this.executable = executable;
	}

	@Override
	public String name() {
		return "codex";
	}

	@Override
	public Optional<String> refusal(AcpSessionOptions options) {
		return Boolean.FALSE.equals(options.operatorSettings())
				? Optional.of("the Codex app server always loads the operator's Codex configuration")
				: Optional.empty();
	}

	@Override
	public AgentExecutionProvider provider(Path directory, AcpSessionOptions options, AcpPermissionAsker asker) {
		return CodexClientProvider.builder()
			.route(CodexRoute.APP_SERVER)
			.codexPath(this.executable)
			.workingDirectory(directory)
			.sandbox(SandboxMode.WORKSPACE_WRITE)
			.approvals(request -> asker.ask(request.toolName(), title(request), kind(request.kind()), request.params())
					? AppServerApprovalDecision.ACCEPT : AppServerApprovalDecision.DECLINE, "untrusted")
			.build();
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
			.build();
	}

}
