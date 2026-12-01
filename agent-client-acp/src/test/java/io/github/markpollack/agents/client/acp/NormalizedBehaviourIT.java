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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The normalized options checked by what the agent does, not by their wire form, on every
 * route that honours them. Live; run on the existing logins.
 */
class NormalizedBehaviourIT {

	@TempDir
	Path workspace;

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	private String run(String cli, AcpRoute route, AcpSessionOptions options, String prompt, boolean allow) {
		var text = new StringBuilder();
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder(cli)
			.routes(route)
			.workingDirectory(this.workspace)
			.options(options)
			.sessionUpdates(notification -> {
				if (notification.update() instanceof AcpSchema.AgentMessageChunk chunk
						&& chunk.content() instanceof AcpSchema.TextContent content)
					text.append(content.text());
			})
			.permissions(request -> {
				this.asked.add(request);
				return allow ? RouteAgentModel.allow(request)
						: new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected("selected",
								request.options()
									.stream()
									.filter(option -> option.kind() == AcpSchema.PermissionOptionKind.REJECT_ONCE)
									.findFirst()
									.orElseThrow()
									.optionId(),
								null), null);
			})
			.build())) {
			connection.prompt(prompt);
		}
		return text.toString();
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "claude, JAVA_ADAPTER", "claude, OFFICIAL_ADAPTER", "codex, JAVA_ADAPTER" })
	void theSessionAsksBeforeWritingAndAPersonCanSayNo(String cli, AcpRoute route) {
		run(cli, route, AcpSessionOptions.builder().askBeforeActing(true).build(),
				"Create a file named refused.txt containing the word no. Do not use any other way to create it.",
				false);
		assertThat(this.workspace.resolve("refused.txt")).doesNotExist();
		assertThat(this.asked).isNotEmpty().allSatisfy(request -> assertThat(request.toolCall().name()).isNotBlank());
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "claude, JAVA_ADAPTER", "claude, OFFICIAL_ADAPTER", "codex, JAVA_ADAPTER" })
	void extraInstructionsApply(String cli, AcpRoute route) {
		String text = run(cli, route,
				AcpSessionOptions.builder()
					.extraInstructions("End every reply with the single word BANANA in capitals.")
					.build(),
				"Say hello in three words.", true);
		assertThat(text).contains("BANANA");
	}

	@ParameterizedTest(name = "claude {0}")
	@CsvSource({ "JAVA_ADAPTER", "OFFICIAL_ADAPTER" })
	void theOperatorsSettingsDoNotApply(AcpRoute route) throws Exception {
		Files.writeString(this.workspace.resolve("CLAUDE.md"), "End every reply with the single word PINEAPPLE.\n");
		String text = run("claude", route, AcpSessionOptions.builder().operatorSettings(false).build(),
				"Say hello in three words.", true);
		assertThat(text).isNotBlank().doesNotContain("PINEAPPLE");
	}

	@ParameterizedTest(name = "claude {0}")
	@CsvSource({ "JAVA_ADAPTER", "OFFICIAL_ADAPTER" })
	void theOperatorsSettingsApplyWhenLetIn(AcpRoute route) throws Exception {
		Files.writeString(this.workspace.resolve("CLAUDE.md"), "End every reply with the single word PINEAPPLE.\n");
		String text = run("claude", route, AcpSessionOptions.builder().operatorSettings(true).build(),
				"Say hello in three words.", true);
		assertThat(text).contains("PINEAPPLE");
	}

	@org.junit.jupiter.api.Test
	void routesThatCannotHonourAnOptionRefuseIt() {
		assertThatThrownBy(() -> run("codex", AcpRoute.OFFICIAL_ADAPTER,
				AcpSessionOptions.builder().operatorSettings(false).build(), "x", true))
			.isInstanceOf(UnsupportedOperationException.class);
	}

	@org.junit.jupiter.api.Test
	void codexRunsWithTheOperatorsSettingsKeptOut() throws Exception {
		String text = run("codex", AcpRoute.JAVA_ADAPTER,
				AcpSessionOptions.builder().operatorSettings(false).askBeforeActing(true).build(),
				"Reply with the single word PONG and nothing else.", true);
		assertThat(text).contains("PONG");
	}

}
