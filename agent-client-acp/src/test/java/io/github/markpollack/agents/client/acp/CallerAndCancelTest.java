/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.agentclientprotocol.sdk.agent.AcpAgent;
import com.agentclientprotocol.sdk.agent.transport.InMemoryTransportPair;
import com.agentclientprotocol.sdk.client.AcpClient;
import com.agentclientprotocol.sdk.client.CancellationSignal;
import com.agentclientprotocol.sdk.forward.AcpForwarder;
import com.agentclientprotocol.sdk.identity.AcpIdentity;
import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The client's session {@code _meta} and caller through the route layer, and the caller
 * and cancellation through the Java adapter, over the in-memory transport with a backend
 * that needs no CLI.
 */
class CallerAndCancelTest {

	private static final AcpCaller ALICE = new AcpCaller("alice", "Alice");

	private static final AcpCaller BOB = new AcpCaller("bob", "Bob");

	@TempDir
	Path workspace;

	private final FakeBackend backend = new FakeBackend();

	private final List<AcpSchema.RequestPermissionRequest> asked = new CopyOnWriteArrayList<>();

	/** Allows, answering as {@code answerer}. */
	private AcpSchema.RequestPermissionResponse allowAs(AcpSchema.RequestPermissionRequest request,
			AcpCaller answerer) {
		this.asked.add(request);
		return new AcpSchema.RequestPermissionResponse(new AcpSchema.PermissionSelected("selected", "allow", null),
				answerer.addToMeta(null));
	}

	private AcpRouteRequest.Builder request() {
		return AcpRouteRequest.builder("claude")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.backend(this.backend)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.permissions(request -> allowAs(request, BOB));
	}

	/**
	 * The application that calls the route has already decided who may use its session, so a
	 * second user's turn in a session the first user opened reaches the CLI: the Java adapter
	 * does not apply the SDK's creator-only session check on top.
	 */
	@Test
	void aSecondUserCanSendATurnInASessionTheFirstUserOpened() {
		var signedIn = new AtomicReference<AcpIdentity>(AcpIdentity.of("bob"));
		try (var connection = AcpRoutes.connect(request().identityCapture(signedIn::get).build())) {
			connection.prompt("first, from bob");
			signedIn.set(AcpIdentity.of("alice"));
			assertThat(connection.prompt("then alice").stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
		}
	}

	@Test
	void theSessionsCallerGoesWithEachPermissionRequestAndTheAnswerSaysWhoGaveIt() {
		try (var connection = AcpRoutes
			.connect(request().caller(ALICE).sessionMeta(Map.of("claimsDesk", Map.of("claim", "42"))).build())) {
			connection.prompt("note it");
		}
		assertThat(this.asked).singleElement().satisfies(request -> {
			assertThat(AcpCaller.fromMeta(request.meta())).contains(ALICE);
			assertThat(request.toolCall().name()).isEqualTo("Write");
		});
		assertThat(this.backend.lastTurnCaller).contains(ALICE);
		assertThat(this.backend.lastAnsweredBy).contains(BOB);
	}

	@Test
	void aPromptsOwnCallerTakesPrecedenceOverTheSessions() {
		var carol = new AcpCaller("carol");
		try (var connection = AcpRoutes.connect(request().caller(ALICE).build())) {
			connection.prompt("note it", carol, new CancellationSignal());
		}
		assertThat(AcpCaller.fromMeta(this.asked.get(0).meta())).contains(carol);
		assertThat(this.backend.lastTurnCaller).contains(carol);
	}

	@Test
	void withNoCallerTheRequestNamesNone() {
		try (var connection = AcpRoutes.connect(request().build())) {
			connection.prompt("note it");
		}
		assertThat(AcpCaller.fromMeta(this.asked.get(0).meta())).isEmpty();
		assertThat(this.backend.lastTurnCaller).isEmpty();
	}

	@Test
	void theClientsMetaMergesWithTheRoutesAndAConflictRefusesTheRoute() {
		var merged = AcpNormalization.merge(
				Map.of("systemPrompt", Map.of("append", "Be brief."), "claudeCode", Map.of("options", Map.of("a", 1))),
				Map.of("claudeCode", Map.of("options", Map.of("b", 2)), "trace", "t-1"));
		assertThat(merged.conflicts()).isEmpty();
		assertThat(merged.meta()).containsEntry("trace", "t-1")
			.containsEntry("systemPrompt", Map.of("append", "Be brief."))
			.containsEntry("claudeCode", Map.of("options", Map.of("b", 2, "a", 1)));
		assertThat(AcpNormalization.merge(Map.of("k", "same"), Map.of("k", "same")).conflicts()).isEmpty();
		var clash = AcpNormalization.merge(Map.of("systemPrompt", Map.of("append", "Be brief.")),
				Map.of("systemPrompt", Map.of("append", "Be long.")));
		assertThat(clash.conflicts()).containsExactly("systemPrompt.append");
		assertThat(clash.meta()).containsEntry("systemPrompt", Map.of("append", "Be brief."));

		assertThatThrownBy(() -> AcpRoutes.connect(AcpRouteRequest.builder("claude")
			.routes(AcpRoute.OFFICIAL_ADAPTER)
			.options(AcpSessionOptions.builder().extraInstructions("Be brief.").build())
			.sessionMeta(Map.of("systemPrompt", Map.of("append", "Be long.")))
			.build())).isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("OFFICIAL_ADAPTER: the session _meta sets [systemPrompt.append]");
	}

	@Test
	void theCallerAndTheSessionMetaMustAgree() {
		assertThatThrownBy(() -> request().caller(ALICE).sessionMeta(BOB.addToMeta(null)).build())
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("bob")
			.hasMessageContaining("alice");
		var agreed = request().caller(ALICE).sessionMeta(ALICE.addToMeta(Map.of("x", 1))).build();
		assertThat(AcpCaller.fromMeta(agreed.clientSessionMeta())).contains(ALICE);
		assertThat(request().sessionMeta(Map.of("x", 1)).build().clientSessionMeta()).isEqualTo(Map.of("x", 1));
	}

	@Test
	void cancelEndsTheTurnAsCancelledAndTheNextPromptFindsTheSessionReady() throws Exception {
		var started = new CountDownLatch(1);
		this.backend.hang = started;
		this.backend.stopLag = java.time.Duration.ofMillis(500);
		var stop = new CancellationSignal();
		try (var connection = AcpRoutes.connect(request().build())) {
			var canceller = Thread.ofVirtual().start(() -> {
				await(started);
				stop.cancel();
			});
			assertThat(connection.prompt("forever", ALICE, stop).stopReason())
				.isEqualTo(AcpSchema.StopReason.CANCELLED);
			canceller.join();
			this.backend.hang = null;
			var again = new CountDownLatch(1);
			this.backend.hang = again;
			var second = Thread.ofVirtual().start(() -> {
				await(again);
				connection.cancel();
			});
			assertThat(connection.prompt("forever again").stopReason()).isEqualTo(AcpSchema.StopReason.CANCELLED);
			second.join();
			this.backend.hang = null;
			assertThat(connection.prompt("note it").stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
		}
	}

	/**
	 * An application that is itself an ACP agent forwards each upstream turn through the
	 * route connection with the SDK's forwarder: the upstream caller reaches the
	 * downstream permission request, the request goes up under the upstream session, the
	 * answerer comes back down, and an upstream cancel stops the downstream execution.
	 */
	@Test
	void aForwardingApplicationPassesTheCallerTheAnswerAndTheCancelThrough() throws Exception {
		var forwarder = AcpForwarder.create();
		var upstreamAsked = new CopyOnWriteArrayList<AcpSchema.RequestPermissionRequest>();
		try (var downstream = AcpRoutes.connect(AcpRouteRequest.builder("claude")
			.routes(AcpRoute.JAVA_ADAPTER)
			.workingDirectory(this.workspace)
			.backend(this.backend)
			.options(AcpSessionOptions.builder().askBeforeActing(true).build())
			.sessionUpdates(forwarder.syncSessionUpdateHandler())
			.permissions(forwarder.syncRequestPermissionHandler())
			.build())) {
			var pair = InMemoryTransportPair.create();
			var app = AcpAgent.sync(pair.agentTransport())
				.initializeHandler(request -> AcpSchema.InitializeResponse.ok())
				.newSessionHandler(request -> new AcpSchema.NewSessionResponse("upstream-1"))
				.promptHandler((request, context) -> forwarder.forward(context, downstream.client(),
						new AcpSchema.PromptRequest(downstream.sessionId(), request.prompt(), null)))
				.build();
			app.start();
			var person = AcpClient.sync(pair.clientTransport()).requestPermissionHandler(request -> {
				upstreamAsked.add(request);
				return new AcpSchema.RequestPermissionResponse(
						new AcpSchema.PermissionSelected("selected", "allow", null), BOB.addToMeta(null));
			}).build();
			try {
				person.initialize();
				String session = person
					.newSession(new AcpSchema.NewSessionRequest(this.workspace.toString(), List.of()))
					.sessionId();
				var answer = person.prompt(new AcpSchema.PromptRequest(session,
						List.of(new AcpSchema.TextContent("note it")), ALICE.addToMeta(null)));
				assertThat(answer.stopReason()).isEqualTo(AcpSchema.StopReason.END_TURN);
				assertThat(upstreamAsked).singleElement().satisfies(request -> {
					assertThat(request.sessionId()).isEqualTo("upstream-1");
					assertThat(AcpCaller.fromMeta(request.meta())).contains(ALICE);
					assertThat(request.toolCall().name()).isEqualTo("Write");
				});
				assertThat(this.backend.lastTurnCaller).contains(ALICE);
				assertThat(this.backend.lastAnsweredBy).contains(BOB);

				var started = new CountDownLatch(1);
				this.backend.hang = started;
				var stop = new CancellationSignal();
				var canceller = Thread.ofVirtual().start(() -> {
					await(started);
					stop.cancel();
				});
				var cancelled = person.prompt(new AcpSchema.PromptRequest(session,
						List.of(new AcpSchema.TextContent("forever")), ALICE.addToMeta(null)), stop);
				assertThat(cancelled.stopReason()).isEqualTo(AcpSchema.StopReason.CANCELLED);
				canceller.join();
			}
			finally {
				person.close();
				app.close();
			}
		}
	}

	private static final ThreadLocal<String> LOCAL = new ThreadLocal<>();

	private static final InheritableThreadLocal<String> INHERITED = new InheritableThreadLocal<>();

	/**
	 * Two sessions opened and prompted at once from two threads, each with its own MDC
	 * entry and thread-locals: no handler of one session may see the other's.
	 */
	@Test
	void concurrentSessionsDoNotSeeEachOthersThreadState() throws Exception {
		var seen = new CopyOnWriteArrayList<String>();
		this.backend.probe = (phase, directory) -> seen.add(phase + " " + directory.getFileName() + " local="
				+ LOCAL.get() + " inherited=" + INHERITED.get() + " mdc=" + MDC.get("request"));
		var failure = new AtomicReference<Throwable>();
		var gate = new CountDownLatch(1);
		var threads = List.of("a", "b").stream().map(name -> Thread.ofPlatform().name("client-" + name).start(() -> {
			try {
				var directory = Files.createDirectories(this.workspace.resolve(name));
				LOCAL.set(name);
				INHERITED.set(name);
				MDC.put("request", name);
				await(gate);
				try (var connection = AcpRoutes.connect(request().workingDirectory(directory)
					.caller(new AcpCaller(name))
					.permissions(request -> allowAs(request, new AcpCaller(name)))
					.build())) {
					connection.prompt("note it");
				}
			}
			catch (Throwable ex) {
				failure.set(ex);
			}
			finally {
				MDC.clear();
			}
		})).toList();
		gate.countDown();
		for (var thread : threads)
			thread.join(TimeUnit.SECONDS.toMillis(30));
		assertThat(failure.get()).isNull();
		assertThat(seen).hasSize(4);
		for (var line : seen) {
			String own = line.split(" ")[1];
			String other = "a".equals(own) ? "b" : "a";
			assertThat(line).as("thread state seen by a handler").doesNotContain("=" + other);
		}
		assertThat(this.asked).hasSize(2)
			.allSatisfy(request -> assertThat(AcpCaller.fromMeta(request.meta())).isPresent());
		assertThat(this.asked.stream().map(request -> AcpCaller.fromMeta(request.meta()).map(AcpCaller::id)))
			.containsExactlyInAnyOrder(Optional.of("a"), Optional.of("b"));
		System.out.println("thread state seen by the adapter's handlers: " + seen);
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
