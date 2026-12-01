/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One {@code codex app-server} process: a long-lived JSON-RPC connection over stdio that
 * holds threads across turns, streams their items and asks this client to approve
 * commands and file changes.
 *
 * <p>
 * Messages are single JSON lines without a {@code jsonrpc} member, as Codex writes them.
 * A thread runs one turn at a time. Approval requests go to the configured
 * {@link AppServerApprovalHandler} on their own virtual thread; without a handler they
 * are declined. Requests this client does not serve (user input, dynamic tools, token
 * refresh) are answered with a JSON-RPC error rather than left to stall the turn.
 *
 * <p>
 * {@link #close()} closes stdin, then destroys the process and every descendant it was
 * seen to start, and waits a bounded time; {@link #terminated()} says whether they all
 * exited.
 */
public final class CodexAppServer implements AutoCloseable {

	private static final Logger logger = LoggerFactory.getLogger(CodexAppServer.class);

	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

	private final AppServerProcess process;

	private final BufferedWriter stdin;

	private final ReentrantLock writing = new ReentrantLock();

	private final AtomicLong ids = new AtomicLong();

	private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();

	private final Map<String, AppServerTurnCollector> turns = new ConcurrentHashMap<>();

	private final AppServerApprovalHandler approvals;

	private final Thread reader;

	private volatile boolean closing;

	private volatile String userAgent = "";

	private CodexAppServer(Process process, AppServerApprovalHandler approvals) {
		this.process = new AppServerProcess(process);
		this.approvals = approvals;
		this.stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
		this.reader = Thread.ofVirtual().name("codex-app-server-out").start(this::readStdout);
	}

	/**
	 * The command line this client launches: {@code codex --no-daemon app-server}, so the
	 * process owns its own server rather than attaching to a shared one.
	 * @param executable the Codex executable
	 * @return the command
	 */
	public static List<String> command(String executable) {
		return List.of(Objects.requireNonNull(executable), "--no-daemon", "app-server");
	}

	/**
	 * Launch the app server and complete the {@code initialize} handshake.
	 * @param executable the Codex executable
	 * @param directory the process working directory
	 * @param environment extra environment variables
	 * @param approvals the approval handler, or null to decline every request
	 * @return a ready connection
	 */
	public static CodexAppServer start(String executable, Path directory, Map<String, String> environment,
			AppServerApprovalHandler approvals) {
		var builder = new ProcessBuilder(command(executable)).directory(directory.toFile());
		builder.environment().putAll(environment == null ? Map.of() : environment);
		Process process;
		try {
			process = builder.start();
		}
		catch (IOException ex) {
			throw new AppServerException("Could not start " + executable + " app-server", ex);
		}
		var server = new CodexAppServer(process, approvals == null ? AppServerApprovalHandler.DECLINE_ALL : approvals);
		try {
			JsonNode result = server.request(AppServerProtocol.INITIALIZE,
					AppServerMessages.initialize("agent-client", AppServerProtocol.PINNED_CODEX_VERSION),
					REQUEST_TIMEOUT);
			server.userAgent = result.path("userAgent").asText("");
			server.notify(AppServerProtocol.INITIALIZED, null);
			return server;
		}
		catch (RuntimeException ex) {
			server.close();
			throw ex;
		}
	}

	/** The user agent Codex reported at the handshake, which names its version. */
	public String userAgent() {
		return this.userAgent;
	}

	/** The process id of the app server. */
	public long pid() {
		return this.process.pid();
	}

	/** Whether the process is still running and this connection is open. */
	public boolean isAlive() {
		return !this.closing && this.process.isAlive();
	}

	/**
	 * Start a thread.
	 * @param spec the thread settings
	 * @return the thread id
	 */
	public String startThread(AppServerThreadSpec spec) {
		JsonNode result = request(AppServerProtocol.THREAD_START, AppServerMessages.threadStart(spec), REQUEST_TIMEOUT);
		return threadId(result);
	}

	/**
	 * Resume an existing thread in this process, for example after the previous process
	 * died. Nothing is replayed; the thread's stored history continues.
	 * @param threadId the thread to resume
	 * @param spec the thread settings
	 * @return the resumed thread id
	 */
	public String resumeThread(String threadId, AppServerThreadSpec spec) {
		JsonNode result = request(AppServerProtocol.THREAD_RESUME, AppServerMessages.threadResume(threadId, spec),
				REQUEST_TIMEOUT);
		return threadId(result);
	}

	/**
	 * What keeping the operator's configuration out of a thread needs: the account's
	 * default model, effort and service tier, and the names of the MCP servers the
	 * operator configured. Reads names only, never configuration values.
	 * @param cwd the directory the thread will run in, for project configuration layers
	 * @return the defaults and server names
	 * @see AppServerThreadSpec#withoutOperatorSettings(AppServerOperatorConfig, String)
	 */
	public AppServerOperatorConfig operatorConfig(Path cwd) {
		JsonNode models = request(AppServerProtocol.MODEL_LIST, AppServerMessages.modelList(), REQUEST_TIMEOUT);
		JsonNode chosen = null;
		for (JsonNode model : models.path("data")) {
			if (model.path("isDefault").asBoolean(false)) {
				chosen = model;
				break;
			}
		}
		JsonNode config = request(AppServerProtocol.CONFIG_READ, AppServerMessages.configRead(cwd), REQUEST_TIMEOUT);
		var servers = new ArrayList<String>();
		config.path("config").path("mcp_servers").fieldNames().forEachRemaining(servers::add);
		return new AppServerOperatorConfig(text(chosen, "id"), text(chosen, "defaultReasoningEffort"),
				text(chosen, "defaultServiceTier"), servers);
	}

	private static String text(JsonNode node, String field) {
		if (node == null)
			return null;
		JsonNode value = node.path(field);
		return value.isTextual() ? value.asText() : null;
	}

	private static String threadId(JsonNode result) {
		String id = result.path("thread").path("id").asText(null);
		if (id == null || id.isBlank())
			throw new AppServerException("The app server returned no thread id");
		return id;
	}

	/**
	 * Run one turn and wait for it to end.
	 * @param threadId the thread
	 * @param text the user input
	 * @param effort the reasoning effort, or null
	 * @param outputSchema a JSON schema for the final message, or null
	 * @param events receives every notification for this turn as it arrives
	 * @param timeout how long to wait for the turn to end
	 * @return how the turn ended
	 * @throws InterruptedException if the waiting thread is interrupted; the turn is
	 * interrupted too
	 * @throws TimeoutException if the turn did not end in time; the turn is interrupted
	 */
	public AppServerTurnResult runTurn(String threadId, String text, String effort, Map<String, Object> outputSchema,
			Consumer<AppServerEvent> events, Duration timeout) throws InterruptedException, TimeoutException {
		var collector = new AppServerTurnCollector(threadId, events == null ? event -> {
		} : events);
		if (this.turns.putIfAbsent(threadId, collector) != null)
			throw new IllegalStateException("Thread " + threadId + " already has a running turn");
		try {
			JsonNode started = request(AppServerProtocol.TURN_START,
					AppServerMessages.turnStart(threadId, text, effort, outputSchema), REQUEST_TIMEOUT);
			collector.turnId(started.path("turn").path("id").asText(null));
			try {
				return collector.done.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
			}
			catch (ExecutionException ex) {
				throw new AppServerException("Turn failed: " + ex.getCause().getMessage(), ex.getCause());
			}
			catch (InterruptedException | TimeoutException ex) {
				interrupt(threadId);
				throw ex;
			}
		}
		finally {
			this.turns.remove(threadId, collector);
		}
	}

	/**
	 * Ask Codex to interrupt the running turn on a thread, if there is one. Returns at
	 * once; the turn ends with status {@code interrupted}.
	 * @param threadId the thread
	 */
	public void interrupt(String threadId) {
		var collector = this.turns.get(threadId);
		String turnId = collector == null ? null : collector.turnId;
		if (turnId == null || !isAlive())
			return;
		try {
			send(AppServerMessages.JSON.createObjectNode()
				.put("id", this.ids.incrementAndGet())
				.put("method", AppServerProtocol.TURN_INTERRUPT)
				.set("params", AppServerMessages.turnInterrupt(threadId, turnId)));
		}
		catch (RuntimeException ex) {
			logger.debug("turn/interrupt not sent: {}", ex.getMessage());
		}
	}

	/**
	 * Whether a turn started through {@link #runTurn} on this thread has not yet ended.
	 * @param threadId the thread
	 * @return true while the turn runs
	 */
	public boolean busy(String threadId) {
		return this.turns.containsKey(threadId);
	}

	/** The last lines Codex wrote to stderr, for diagnostics. */
	public List<String> stderrTail() {
		return this.process.stderrTail();
	}

	JsonNode request(String method, JsonNode params, Duration timeout) {
		long id = this.ids.incrementAndGet();
		var reply = new CompletableFuture<JsonNode>();
		this.pending.put(id, reply);
		try {
			ObjectNode message = AppServerMessages.JSON.createObjectNode().put("id", id).put("method", method);
			message.set("params", params);
			send(message);
			return reply.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AppServerException(method + " interrupted", ex);
		}
		catch (TimeoutException ex) {
			throw new AppServerException(method + " got no response within " + timeout, ex);
		}
		catch (ExecutionException ex) {
			throw new AppServerException(method + " failed: " + ex.getCause().getMessage(), ex.getCause());
		}
		finally {
			this.pending.remove(id);
		}
	}

	private void notify(String method, JsonNode params) {
		ObjectNode message = AppServerMessages.JSON.createObjectNode().put("method", method);
		if (params != null)
			message.set("params", params);
		send(message);
	}

	private void send(JsonNode message) {
		if (this.closing)
			throw new AppServerException("The app server connection is closed");
		this.writing.lock();
		try {
			this.stdin.write(AppServerMessages.JSON.writeValueAsString(message));
			this.stdin.write('\n');
			this.stdin.flush();
		}
		catch (IOException ex) {
			throw new AppServerException("Could not write to the app server", ex);
		}
		finally {
			this.writing.unlock();
		}
		this.process.observe();
	}

	private void readStdout() {
		try (BufferedReader lines = AppServerProcess.reader(this.process.stdout())) {
			String line;
			while ((line = lines.readLine()) != null) {
				if (line.isBlank())
					continue;
				try {
					dispatch(AppServerMessages.JSON.readTree(line));
				}
				catch (IOException | RuntimeException ex) {
					logger.warn("Unreadable app-server message: {}", ex.getMessage());
				}
			}
		}
		catch (IOException ex) {
			if (!this.closing)
				logger.debug("app-server stdout ended: {}", ex.getMessage());
		}
		finally {
			endOfStream();
		}
	}

	private void dispatch(JsonNode message) {
		JsonNode id = message.get("id");
		String method = message.path("method").asText(null);
		if (method == null && id != null) {
			var reply = this.pending.get(id.asLong());
			if (reply == null)
				return;
			if (message.has("error"))
				reply.completeExceptionally(new AppServerException(message.get("error").toString()));
			else
				reply.complete(message.path("result"));
			return;
		}
		if (method == null)
			return;
		if (id != null) {
			Thread.ofVirtual().name("codex-app-server-request").start(() -> answer(id, method, message.path("params")));
			return;
		}
		var event = new AppServerEvent(method, AppServerApprovals.text(message.path("params"), "threadId"),
				turnIdOf(message.path("params")), message.path("params"));
		event.threadId().map(this.turns::get).ifPresent(turn -> turn.accept(event));
	}

	private static Optional<String> turnIdOf(JsonNode params) {
		var direct = AppServerApprovals.text(params, "turnId");
		return direct.isPresent() ? direct : AppServerApprovals.text(params.path("turn"), "id");
	}

	private void answer(JsonNode id, String method, JsonNode params) {
		var turn = AppServerApprovals.threadOf(method, params).map(this.turns::get);
		turn.ifPresent(AppServerTurnCollector::approvalAsked);
		ObjectNode reply = AppServerApprovals.reply(id, method, params, this.approvals,
				request -> turn.map(collector -> collector.withChanges(request)).orElse(request));
		try {
			send(reply);
		}
		catch (RuntimeException ex) {
			logger.debug("Could not answer {}: {}", method, ex.getMessage());
		}
	}

	private void endOfStream() {
		var gone = new AppServerException(
				"The app server exited" + (this.closing ? "" : ": " + this.process.lastStderr()));
		this.pending.values().forEach(reply -> reply.completeExceptionally(gone));
		this.turns.values().forEach(turn -> turn.done.completeExceptionally(gone));
	}

	/**
	 * Whether the process and every descendant seen to start have exited and both output
	 * streams have ended. Meaningful after {@link #close()}.
	 */
	public boolean terminated() {
		return this.process.terminated() && !this.reader.isAlive();
	}

	/**
	 * Close stdin, destroy the process and its observed descendants, and wait a bounded
	 * time for them to exit. Idempotent.
	 */
	@Override
	public void close() {
		if (this.closing)
			return;
		this.process.observe();
		this.closing = true;
		try {
			this.stdin.close();
		}
		catch (IOException ex) {
			// the process may already be gone
		}
		this.process.destroy(this.reader);
	}

}
