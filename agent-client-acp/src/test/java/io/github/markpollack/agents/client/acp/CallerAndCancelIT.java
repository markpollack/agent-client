/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.agentclientprotocol.sdk.client.CancellationSignal;
import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The caller and cancellation end to end through the Java adapter, on the real CLIs.
 * Live; run on the existing logins.
 */
class CallerAndCancelIT {

	private static final AcpCaller ALICE = new AcpCaller("alice", "Alice");

	/** When the cancel is sent: well inside a turn that takes minutes. */
	private static final Duration MID_TURN = Duration.ofSeconds(20);

	@TempDir
	Path workspace;

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "claude", "codex" })
	void eachPermissionRequestCarriesTheSessionsCaller(String cli) {
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder(cli)
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.caller(ALICE)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.permissions(request -> {
				this.asked.add(request);
				return reject(request);
			})
			.build())) {
			connection.prompt(
					"Create a file named called.txt containing the word hi. Do not use any other way to create it.");
		}
		assertThat(this.workspace.resolve("called.txt")).doesNotExist();
		assertThat(this.asked).isNotEmpty().allSatisfy(request -> {
			assertThat(AcpCaller.fromMeta(request.meta())).contains(ALICE);
			assertThat(request.toolCall().name()).isNotBlank();
		});
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "claude", "codex" })
	void cancellingMidTurnEndsItAsCancelled(String cli) throws Exception {
		var stop = new CancellationSignal();
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder(cli)
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.build())) {
			// The Java Claude route streams whole messages, not tokens, so a long answer
			// sends nothing until it ends: cancel on a timer, well inside the turn.
			var canceller = Thread.ofVirtual().start(() -> {
				try {
					Thread.sleep(MID_TURN.toMillis());
					stop.cancel();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			});
			var start = Instant.now();
			var response = connection.prompt("Write the numbers from 1 to 3000 in words, one per line, in your reply. "
					+ "Do not use any tools and do not stop early.", ALICE, stop);
			canceller.join();
			assertThat(response.stopReason()).isEqualTo(AcpSchema.StopReason.CANCELLED);
			assertThat(Duration.between(start, Instant.now())).isLessThan(MID_TURN.plus(Duration.ofSeconds(45)));
			var after = connection.prompt("Reply with the single word ready.");
			assertThat(after.stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
		}
	}

	private static AcpSchema.RequestPermissionResponse reject(AcpSchema.RequestPermissionRequest request) {
		return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected("selected",
				request.options()
					.stream()
					.filter(option -> option.kind() == AcpSchema.PermissionOptionKind.REJECT_ONCE)
					.findFirst()
					.orElseThrow()
					.optionId(),
				null), null);
	}

}
