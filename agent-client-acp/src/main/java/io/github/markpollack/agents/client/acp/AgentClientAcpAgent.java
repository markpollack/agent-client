/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.agentclientprotocol.sdk.agent.AcpAgent;
import com.agentclientprotocol.sdk.agent.AcpSyncAgent;
import com.agentclientprotocol.sdk.agent.SyncPromptContext;
import com.agentclientprotocol.sdk.identity.AcpSessionAccess;
import com.agentclientprotocol.sdk.spec.AcpAgentTransport;
import com.agentclientprotocol.sdk.spec.AcpCaller;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.client.AgentClient;
import io.github.markpollack.agents.client.AgentClientEvent;
import io.github.markpollack.agents.client.AgentClientResponse;
import io.github.markpollack.agents.client.AgentExecution;
import io.github.markpollack.agents.client.AgentExecutionException;
import io.github.markpollack.agents.client.AgentSession;
import io.github.markpollack.agents.client.EventKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Java ACP adapter: Agent Client's providers served as an ACP agent, so a CLI that
 * does not speak ACP is reached over ACP without an adapter process.
 *
 * <p>
 * Each ACP session is one retained Agent Client session, so the conversation is kept
 * across turns. Each turn streams the provider's progress as session updates: agent text
 * as message chunks and tool use as tool calls. Permission requests from the provider
 * (Claude Code's pre-tool-use hook, Codex's approvals) become
 * {@code session/request_permission} to the ACP client and wait for its answer; nothing
 * is approved on the client's behalf. A cancelled turn cancels the execution.
 *
 * <p>
 * Portable session options arrive in {@code session/new} {@code _meta} under
 * {@link AcpSessionOptions#META_KEY}. Options the backend cannot honour fail the session
 * before it starts.
 *
 * <p>
 * <b>Callers.</b> A caller in {@code session/new} {@code _meta} is the session's; a
 * caller in a prompt's {@code _meta} is that turn's and takes precedence. The turn's
 * caller goes with each permission request of the turn, and the backend reads it, and who
 * answered, from its {@link AcpPermissionAsker}. This adapter is the downstream agent of
 * a forwarding application, not a forwarder itself: it bridges to Agent Client providers
 * rather than to another ACP client, so the SDK's {@code AcpForwarder} belongs in the
 * application in front of it.
 *
 * <p>
 * <b>Who may use a session.</b> The application in front of this adapter decides who
 * may use its sessions, so any identity the application forwards may act on any
 * session: a supervisor can send a turn in a session an adjuster opened. The SDK's
 * default creator-only check is not applied here.
 */
public final class AgentClientAcpAgent implements AutoCloseable {

	private static final Logger logger = LoggerFactory.getLogger(AgentClientAcpAgent.class);

	/** How long a turn waits for its last progress events after its result. */
	private static final Duration DRAIN = Duration.ofSeconds(5);

	/**
	 * How long a cancelled turn waits for its execution to stop before it answers, so the
	 * session is ready for the next prompt.
	 */
	private static final Duration STOP_WAIT = Duration.ofSeconds(30);

	/** Permission requests wait for a person, so requests to the client may take long. */
	private static final Duration CLIENT_REQUEST_TIMEOUT = Duration.ofMinutes(30);

	private final AcpBackend backend;

	private final Map<String, Session> sessions = new ConcurrentHashMap<>();

	private final AcpSyncAgent agent;

	private AgentClientAcpAgent(AcpBackend backend, AcpAgentTransport transport) {
		this.backend = backend;
		this.agent = AcpAgent.sync(transport)
			.requestTimeout(CLIENT_REQUEST_TIMEOUT)
			.sessionAccess(AcpSessionAccess.anyone())
			.agentInfo(new AcpSchema.Implementation("agent-client-" + backend.name(), "Agent Client " + backend.name(),
					"java-adapter"))
			.initializeHandler(request -> AcpSchema.InitializeResponse.ok())
			.newSessionHandler(this::newSession)
			.promptHandler(this::prompt)
			.closeSessionHandler(request -> {
				close(request.sessionId());
				return new AcpSchema.CloseSessionResponse(null);
			})
			.build();
	}

	/**
	 * Serve a backend on an agent transport, such as the agent side of an in-memory pair,
	 * and start answering at once.
	 * @param backend the CLI to serve
	 * @param transport the agent-side transport
	 * @return the running adapter; close it to end every session
	 */
	public static AgentClientAcpAgent start(AcpBackend backend, AcpAgentTransport transport) {
		var adapter = new AgentClientAcpAgent(backend, transport);
		adapter.agent.start();
		return adapter;
	}

	/**
	 * Serve a backend on stdio, for a client that launches this JVM as its agent process.
	 * Blocks until the client disconnects.
	 * @param backend the CLI to serve
	 * @param transport the stdio agent transport
	 */
	public static void run(AcpBackend backend, AcpAgentTransport transport) {
		try (var adapter = new AgentClientAcpAgent(backend, transport)) {
			adapter.agent.run();
		}
	}

	private AcpSchema.NewSessionResponse newSession(AcpSchema.NewSessionRequest request) {
		var options = AcpSessionOptions.fromMeta(request.meta());
		this.backend.refusal(options).ifPresent(reason -> {
			throw new UnsupportedOperationException(reason);
		});
		Path directory = Path.of(request.cwd()).toAbsolutePath().normalize();
		String sessionId = UUID.randomUUID().toString();
		var asker = new AcpPermissionAsker(sessionId);
		var client = AgentClient.builder(this.backend.provider(directory, options, asker)).build();
		try {
			var agentOptions = this.backend.options(directory, options);
			AgentSession session = client.sessions()
				.create(spec -> spec.workingDirectory(directory).options(agentOptions));
			this.sessions.put(sessionId,
					new Session(client, session, asker, AcpCaller.fromMeta(request.meta()).orElse(null)));
			return new AcpSchema.NewSessionResponse(sessionId);
		}
		catch (RuntimeException ex) {
			client.close();
			throw ex;
		}
	}

	private AcpSchema.PromptResponse prompt(AcpSchema.PromptRequest request, SyncPromptContext context) {
		var session = this.sessions.get(request.sessionId());
		if (session == null)
			throw new IllegalArgumentException("Unknown session " + request.sessionId());
		session.asker.bind(context, context.getCaller() != null ? context.getCaller() : session.caller);
		try {
			return run(session, request, context);
		}
		catch (CancellationException ex) {
			return AcpSchema.PromptResponse.cancelled();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return AcpSchema.PromptResponse.cancelled();
		}
		catch (AgentExecutionException ex) {
			logger.warn("Turn failed in session {}: {}", request.sessionId(), ex.getMessage());
			context.sendMessage("The agent run failed: " + ex.getMessage());
			return AcpSchema.PromptResponse.endTurn();
		}
		finally {
			session.asker.unbind();
		}
	}

	private static AcpSchema.PromptResponse run(Session session, AcpSchema.PromptRequest request,
			SyncPromptContext context) throws InterruptedException {
		var streamed = new AtomicBoolean();
		var outcome = new CountDownLatch(1);
		var execution = session.session.goal(text(request.prompt()))
			.onEvent(event -> stream(context, event, streamed, outcome))
			.runAsync();
		context.onCancel(() -> execution.cancel(true));
		AgentClientResponse response;
		try {
			response = execution.result();
		}
		catch (CancellationException ex) {
			awaitStopped(execution, request.sessionId());
			throw ex;
		}
		if (!outcome.await(DRAIN.toMillis(), TimeUnit.MILLISECONDS))
			logger.debug("Progress for session {} still draining after {}", request.sessionId(), DRAIN);
		String result = response.getResult();
		if (!streamed.get() && result != null && !result.isBlank())
			context.sendMessage(result);
		return context.isCancelled() ? AcpSchema.PromptResponse.cancelled() : AcpSchema.PromptResponse.endTurn();
	}

	/**
	 * A cancelled execution's result arrives as soon as it is cancelled, while the
	 * provider may still be stopping; the session takes the next prompt only once it has
	 * stopped.
	 */
	private static void awaitStopped(AgentExecution execution, String sessionId) throws InterruptedException {
		try {
			execution.awaitTermination(STOP_WAIT);
		}
		catch (TimeoutException ex) {
			logger.warn("Cancelled turn in session {} still stopping after {}", sessionId, STOP_WAIT);
		}
	}

	private static void stream(SyncPromptContext context, AgentClientEvent event, AtomicBoolean streamed,
			CountDownLatch outcome) {
		if (event.kind() == EventKind.OUTCOME) {
			outcome.countDown();
			return;
		}
		if (event.data().get("text") instanceof String text && !text.isBlank()) {
			context.sendMessage(text);
			streamed.set(true);
		}
		if (event.data().get("toolNames") instanceof List<?> tools)
			tools.forEach(tool -> toolCall(context, String.valueOf(tool), String.valueOf(tool)));
		if (event.data().get("command") instanceof String command)
			toolCall(context, "shell", command);
	}

	private static void toolCall(SyncPromptContext context, String name, String title) {
		context.sendSessionUpdate(new AcpSchema.ToolCall("tool_call", UUID.randomUUID().toString(), title, name,
				AcpSchema.ToolKind.OTHER, AcpSchema.ToolCallStatus.IN_PROGRESS, null, null, null, null, null));
	}

	static String text(List<AcpSchema.ContentBlock> prompt) {
		var text = new StringBuilder();
		for (var block : prompt)
			if (block instanceof AcpSchema.TextContent content) {
				if (!text.isEmpty())
					text.append('\n');
				text.append(content.text());
			}
		return text.toString();
	}

	private void close(String sessionId) {
		var session = this.sessions.remove(sessionId);
		if (session != null)
			session.client.close();
	}

	/** Close every session and stop answering. */
	@Override
	public void close() {
		List.copyOf(this.sessions.keySet()).forEach(this::close);
		this.agent.close();
	}

	private record Session(AgentClient client, AgentSession session, AcpPermissionAsker asker, AcpCaller caller) {
	}

}
