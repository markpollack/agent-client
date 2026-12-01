/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.client.DefaultAgentOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The route layer and the Java adapter end to end over the in-memory transport, with a
 * backend that needs no CLI.
 */
class AcpRoutesTest {

	@TempDir
	Path workspace;

	private final FakeBackend backend = new FakeBackend();

	private final List<AcpSchema.SessionUpdate> updates = new CopyOnWriteArrayList<>();

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	private AcpRouteRequest.Builder request(String answer) {
		return AcpRouteRequest.builder("claude")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.backend(this.backend)
			.sessionUpdates(notification -> this.updates.add(notification.update()))
			.permissions(request -> {
				this.asked.add(request);
				return new AcpSchema.RequestPermissionResponse(
						new AcpSchema.PermissionSelected("selected", answer, null), null);
			});
	}

	private String text() {
		var text = new StringBuilder();
		for (var update : this.updates)
			if (update instanceof AcpSchema.AgentMessageChunk chunk
					&& chunk.content() instanceof AcpSchema.TextContent content)
				text.append(content.text());
		return text.toString();
	}

	@Test
	void theJavaAdapterKeepsTheSessionAcrossTurnsAndStreams() {
		try (var connection = AcpRoutes.connect(
				request("allow").options(AcpSessionOptions.builder().extraInstructions("Be brief.").build()).build())) {
			assertThat(connection.route()).isEqualTo(AcpRoute.JAVA_ADAPTER);
			assertThat(connection.cli().name()).isEqualTo("claude");
			assertThat(connection.prompt("one").stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
			assertThat(connection.prompt("two").stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
			assertThat(connection.client()).isNotNull();
		}
		assertThat(this.backend.sessions).hasValue(1);
		assertThat(this.backend.lastInstructions).isEqualTo("Be brief.");
		assertThat(text()).contains("turn 1: acted one").contains("turn 2: acted two");
		assertThat(this.updates)
			.anyMatch(update -> update instanceof AcpSchema.ToolCall call && "Write".equals(call.name()));
		assertThat(this.asked).isEmpty();
	}

	@Test
	void askingBeforeActingBridgesEachPermissionRequestWithItsToolNamed() {
		try (var allowing = AcpRoutes
			.connect(request("allow").options(AcpSessionOptions.builder().askBeforeActing(true).build()).build())) {
			allowing.prompt("write");
		}
		assertThat(text()).contains("allowed write");
		assertThat(this.asked).singleElement().satisfies(request -> {
			assertThat(request.toolCall().name()).isEqualTo("Write");
			assertThat(request.toolCall().kind()).isEqualTo(AcpSchema.ToolKind.EDIT);
			assertThat(request.options()).extracting(AcpSchema.PermissionOption::kind)
				.containsExactly(AcpSchema.PermissionOptionKind.ALLOW_ONCE, AcpSchema.PermissionOptionKind.REJECT_ONCE);
		});
		this.updates.clear();
		try (var rejecting = AcpRoutes
			.connect(request("reject").options(AcpSessionOptions.builder().askBeforeActing(true).build()).build())) {
			rejecting.prompt("write");
		}
		assertThat(text()).contains("denied write");
	}

	@Test
	void withoutAPermissionHandlerNothingIsApproved() {
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder("claude")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.backend(this.backend)
			.sessionUpdates(notification -> this.updates.add(notification.update()))
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.build())) {
			connection.prompt("write");
		}
		assertThat(text()).contains("denied write");
	}

	@Test
	void aCancelledTurnStopsTheExecution() throws Exception {
		var started = new CountDownLatch(1);
		this.backend.hang = started;
		try (var connection = AcpRoutes.connect(request("allow").build())) {
			var cancel = Thread.ofVirtual().start(() -> {
				try {
					started.await(10, TimeUnit.SECONDS);
					connection.client().cancel(new AcpSchema.CancelNotification(connection.sessionId()));
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			});
			assertThat(connection.prompt("forever").stopReason()).isEqualTo(AcpSchema.StopReason.CANCELLED);
			cancel.join();
		}
	}

	@Test
	void anOptionNoRouteCanHonourIsRefusedWithEachReason() {
		assertThatThrownBy(() -> AcpRoutes.connect(request("allow").routes(AcpRoute.JAVA_ADAPTER, AcpRoute.NATIVE)
			.options(AcpSessionOptions.builder().operatorSettings(true).build())
			.build())).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("JAVA_ADAPTER: fake keeps operator settings out")
			.hasMessageContaining("NATIVE: not offered for claude");
		assertThat(this.backend.sessions).hasValue(0);
		assertThatThrownBy(() -> AcpRoutes.connect(AcpRouteRequest.builder("grok")
			.routes(AcpRoute.NATIVE)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.build())).hasMessageContaining("no verified option mapping for native grok");
		assertThatThrownBy(() -> AcpRoutes.connect(AcpRouteRequest.builder("codex")
			.routes(AcpRoute.OFFICIAL_ADAPTER)
			.options(AcpSessionOptions.builder().extraInstructions("x").build())
			.build())).hasMessageContaining("official codex adapter");
	}

	@Test
	void theClaudeNodeAdapterGetsItsOwnWireForm() {
		var all = AcpNormalization.form(AcpCli.claude(), AcpRoute.OFFICIAL_ADAPTER,
				AcpSessionOptions.builder()
					.extraInstructions("Be brief.")
					.operatorSettings(false)
					.askBeforeActing(true)
					.build());
		assertThat(all.meta()).containsEntry("systemPrompt", Map.of("append", "Be brief."))
			.containsEntry("claudeCode", Map.of("options", Map.of("settingSources", List.of())));
		assertThat(all.mode()).contains("default");
		var open = AcpNormalization.form(AcpCli.claude(), AcpRoute.OFFICIAL_ADAPTER,
				AcpSessionOptions.builder().operatorSettings(true).askBeforeActing(false).build());
		assertThat(open.meta()).containsEntry("claudeCode",
				Map.of("options", Map.of("settingSources", List.of("user", "project", "local"))));
		assertThat(open.mode()).contains("bypassPermissions");
		var none = AcpNormalization.form(AcpCli.claude(), AcpRoute.OFFICIAL_ADAPTER, AcpSessionOptions.defaults());
		assertThat(none.meta()).isEmpty();
		assertThat(none.mode()).isEmpty();
		assertThat(AcpNormalization.form(AcpCli.grok(), AcpRoute.NATIVE, AcpSessionOptions.defaults()).meta())
			.isEmpty();
		assertThat(AcpNormalization
			.form(AcpCli.claude(), AcpRoute.JAVA_ADAPTER, AcpSessionOptions.builder().askBeforeActing(true).build())
			.meta()).containsEntry(AcpSessionOptions.META_KEY, Map.of("askBeforeActing", true));
	}

	@Test
	void aPermissionRequestIsNamedFromTheClaudeAdapterMeta() {
		var unnamed = new AcpSchema.ToolCallUpdate("t", "Write notes", null, AcpSchema.ToolKind.EDIT,
				AcpSchema.ToolCallStatus.PENDING, null, null, null, null,
				Map.of("claudeCode", Map.of("toolName", "Write")));
		var named = AcpNormalization.namedTool(new AcpSchema.RequestPermissionRequest("s", unnamed, List.of(), null));
		assertThat(named.toolCall().name()).isEqualTo("Write");
		var bare = new AcpSchema.ToolCallUpdate("t", "x", null, null, null, null, null, null, null, null);
		assertThat(AcpNormalization.namedTool(new AcpSchema.RequestPermissionRequest("s", bare, List.of(), null))
			.toolCall()
			.name()).isNull();
		var request = new AcpSchema.RequestPermissionRequest("s", null, List.of(), null);
		assertThat(AcpNormalization.namedTool(request)).isSameAs(request);
	}

	@Test
	void optionsTravelInMetaAndBack() {
		var options = AcpSessionOptions.builder()
			.extraInstructions("x")
			.operatorSettings(false)
			.askBeforeActing(true)
			.build();
		assertThat(AcpSessionOptions.fromMeta(Map.of(AcpSessionOptions.META_KEY, options.toMeta()))).isEqualTo(options);
		assertThat(AcpSessionOptions.fromMeta(null).isEmpty()).isTrue();
		assertThat(AcpSessionOptions.fromMeta(Map.of("other", 1))).isEqualTo(AcpSessionOptions.defaults());
	}

	@Test
	void theRegistryKnowsItsClis() {
		assertThat(AcpCli.named("Claude-Code").commands().get(AcpRoute.OFFICIAL_ADAPTER)).containsExactly("npx", "-y",
				AcpCli.CLAUDE_AGENT_ACP);
		assertThat(AcpCli.named("codex").offers(AcpRoute.JAVA_ADAPTER)).isTrue();
		assertThat(AcpCli.named("grok").offers(AcpRoute.JAVA_ADAPTER)).isFalse();
		assertThat(AcpCli.claude()
			.withCommand(AcpRoute.OFFICIAL_ADAPTER, List.of("claude-agent-acp"))
			.commands()
			.get(AcpRoute.OFFICIAL_ADAPTER)).containsExactly("claude-agent-acp");
		assertThatThrownBy(() -> AcpCli.named("nope")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AcpCli.claude().withCommand(AcpRoute.JAVA_ADAPTER, List.of("x")))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void theBackendsMapTheirOptions() {
		var claude = new ClaudeAcpBackend();
		assertThat(claude.name()).isEqualTo("claude");
		assertThat(claude.refusal(AcpSessionOptions.builder().operatorSettings(true).build())).isEmpty();
		assertThat(claude.provider(this.workspace, AcpSessionOptions.builder().operatorSettings(false).build(),
				new AcpPermissionAsker("s")))
			.isNotNull();
		assertThat(claude.provider(this.workspace, AcpSessionOptions.builder().operatorSettings(true).build(),
				new AcpPermissionAsker("s")))
			.isNotNull();
		var ask = AcpSessionOptions.builder().extraInstructions("x").askBeforeActing(true).build();
		var claudeOptions = claude.options(this.workspace, ask);
		assertThat(claudeOptions.getSystemInstructions()).isEqualTo("x");
		assertThat(claudeOptions.isAutoApprove()).isFalse();
		assertThat(claude.provider(this.workspace, ask, new AcpPermissionAsker("s"))).isNotNull();
		assertThat(ClaudeAcpBackend.kind("Bash")).isEqualTo(AcpSchema.ToolKind.EXECUTE);
		assertThat(ClaudeAcpBackend.kind("Grep")).isEqualTo(AcpSchema.ToolKind.SEARCH);
		assertThat(ClaudeAcpBackend.kind("Read")).isEqualTo(AcpSchema.ToolKind.READ);
		assertThat(ClaudeAcpBackend.kind("WebFetch")).isEqualTo(AcpSchema.ToolKind.FETCH);
		assertThat(ClaudeAcpBackend.kind("Task")).isEqualTo(AcpSchema.ToolKind.OTHER);
		var codex = new CodexAcpBackend();
		assertThat(codex.name()).isEqualTo("codex");
		assertThat(codex.refusal(AcpSessionOptions.builder().operatorSettings(true).build())).isEmpty();
		assertThat(codex.refusal(AcpSessionOptions.builder().operatorSettings(false).build())).isEmpty();
		assertThat(codex.options(this.workspace, AcpSessionOptions.defaults()).isAutoApprove()).isTrue();
		assertThat(codex.options(this.workspace, AcpSessionOptions.defaults()).getModel()).isNull();
		assertThat(codex.provider(this.workspace, ask, new AcpPermissionAsker("s"))).isNotNull();
		assertThat(codex.provider(this.workspace, AcpSessionOptions.builder().operatorSettings(false).build(),
				new AcpPermissionAsker("s")))
			.isNotNull();
		var configured = new CodexAcpBackend(new CodexSettings("gpt-x", "high", "/opt/codex"));
		var mapped = configured.options(this.workspace, AcpSessionOptions.defaults());
		assertThat(mapped.getModel()).isEqualTo("gpt-x");
		assertThat(((DefaultAgentOptions) mapped).getEffort()).isEqualTo("high");
		assertThat(new CodexAcpBackend("/opt/codex").options(this.workspace, AcpSessionOptions.defaults()).getModel())
			.isNull();
		assertThat(new AcpPermissionAsker("s").ask("Write", "w", AcpSchema.ToolKind.EDIT, Map.of())).isFalse();
	}

}
