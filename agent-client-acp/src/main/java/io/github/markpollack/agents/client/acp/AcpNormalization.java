/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.agentclientprotocol.sdk.spec.AcpSchema;

/**
 * Each route's wire form for the portable session options, and the refusal for an option
 * a route cannot honour.
 *
 * <table>
 * <caption>Mapping</caption>
 * <tr>
 * <th>Option</th>
 * <th>Claude, official Node adapter</th>
 * <th>Java adapter</th>
 * </tr>
 * <tr>
 * <td>extra instructions</td>
 * <td>{@code _meta.systemPrompt.append}</td>
 * <td>appended system prompt (Claude), developer instructions (Codex)</td>
 * </tr>
 * <tr>
 * <td>operator settings</td>
 * <td>{@code _meta.claudeCode.options.settingSources}: {@code []} or
 * {@code ["user","project","local"]}</td>
 * <td>Claude: {@code --setting-sources ""} or {@code user,project,local}; Codex: kept out
 * of the thread as far as the app server allows (account defaults, operator MCP servers
 * disabled, apps and plugins off; the global {@code AGENTS.md} still applies)</td>
 * </tr>
 * <tr>
 * <td>ask before acting</td>
 * <td>{@code session/set_mode} {@code default} or {@code bypassPermissions}</td>
 * <td>auto-approve off, permission requests bridged to the client</td>
 * </tr>
 * <tr>
 * <td>tool name</td>
 * <td>{@code toolCall.name}, else {@code _meta.claudeCode.toolName}</td>
 * <td>{@code toolCall.name}</td>
 * </tr>
 * </table>
 *
 * <p>
 * Native ACP CLIs and the official Codex adapter have no verified mapping yet, so any set
 * option refuses those routes.
 */
final class AcpNormalization {

	private AcpNormalization() {
	}

	/** How one session starts on one route. */
	record SessionForm(Map<String, Object> meta, Optional<String> mode) {
	}

	static Optional<String> refusal(AcpCli cli, AcpRoute route, AcpSessionOptions options, AcpBackend backend) {
		return switch (route) {
			case JAVA_ADAPTER ->
				backend == null ? Optional.of("no Java adapter for " + cli.name()) : backend.refusal(options);
			case OFFICIAL_ADAPTER -> "claude".equals(cli.name()) || options.isEmpty() ? Optional.empty()
					: Optional.of("no verified option mapping for the official " + cli.name() + " adapter");
			case NATIVE -> options.isEmpty() ? Optional.empty()
					: Optional.of("no verified option mapping for native " + cli.name());
		};
	}

	static SessionForm form(AcpCli cli, AcpRoute route, AcpSessionOptions options) {
		if (route == AcpRoute.JAVA_ADAPTER)
			return new SessionForm(Map.of(AcpSessionOptions.META_KEY, options.toMeta()), Optional.empty());
		if (route == AcpRoute.OFFICIAL_ADAPTER && "claude".equals(cli.name()))
			return claudeNode(options);
		return new SessionForm(Map.of(), Optional.empty());
	}

	private static SessionForm claudeNode(AcpSessionOptions options) {
		Map<String, Object> meta = new LinkedHashMap<>();
		if (options.extraInstructions() != null)
			meta.put("systemPrompt", Map.of("append", options.extraInstructions()));
		if (options.operatorSettings() != null)
			meta.put("claudeCode", Map.of("options", Map.of("settingSources",
					options.operatorSettings() ? List.of("user", "project", "local") : List.of())));
		Optional<String> mode = options.askBeforeActing() == null ? Optional.empty()
				: Optional.of(options.askBeforeActing() ? "default" : "bypassPermissions");
		return new SessionForm(meta, mode);
	}

	/**
	 * The permission request with its tool named in {@code toolCall.name}: as sent, or
	 * from the Claude adapter's {@code _meta.claudeCode.toolName}.
	 */
	static AcpSchema.RequestPermissionRequest namedTool(AcpSchema.RequestPermissionRequest request) {
		var call = request.toolCall();
		if (call == null || call.name() != null)
			return request;
		Optional<String> name = Optional.ofNullable(call.meta())
			.map(meta -> meta.get("claudeCode"))
			.filter(Map.class::isInstance)
			.map(claude -> ((Map<?, ?>) claude).get("toolName"))
			.filter(String.class::isInstance)
			.map(String.class::cast);
		if (name.isEmpty())
			return request;
		var named = new AcpSchema.ToolCallUpdate(call.toolCallId(), call.title(), name.get(), call.kind(),
				call.status(), call.content(), call.locations(), call.rawInput(), call.rawOutput(), call.meta());
		return new AcpSchema.RequestPermissionRequest(request.sessionId(), named, request.options(), request.meta());
	}

}
