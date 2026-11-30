/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codexsdk.appserver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The app server's operating-system side: the process, every descendant it was seen to
 * start, the tail of its stderr, and a bounded teardown.
 */
final class AppServerProcess {

	private static final Duration CLOSE_BUDGET = Duration.ofSeconds(5);

	private static final int STDERR_LINES = 200;

	private final Process process;

	private final Map<Long, ProcessHandle> owned = new ConcurrentHashMap<>();

	private final Deque<String> stderr = new ArrayDeque<>();

	private final Thread errorReader;

	AppServerProcess(Process process) {
		this.process = process;
		observe();
		this.errorReader = Thread.ofVirtual().name("codex-app-server-err").start(this::readStderr);
	}

	static BufferedReader reader(InputStream stream) {
		return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
	}

	InputStream stdout() {
		return this.process.getInputStream();
	}

	long pid() {
		return this.process.pid();
	}

	boolean isAlive() {
		return this.process.isAlive();
	}

	/** Record the process and its current descendants as owned. */
	void observe() {
		var root = this.process.toHandle();
		this.owned.put(root.pid(), root);
		root.descendants().forEach(child -> this.owned.put(child.pid(), child));
	}

	List<String> stderrTail() {
		synchronized (this.stderr) {
			return List.copyOf(this.stderr);
		}
	}

	String lastStderr() {
		var tail = stderrTail();
		return tail.isEmpty() ? "no stderr" : tail.get(tail.size() - 1);
	}

	private void readStderr() {
		try (BufferedReader lines = reader(this.process.getErrorStream())) {
			String line;
			while ((line = lines.readLine()) != null) {
				synchronized (this.stderr) {
					if (this.stderr.size() == STDERR_LINES)
						this.stderr.removeFirst();
					this.stderr.addLast(line);
				}
			}
		}
		catch (IOException ex) {
			// stderr is diagnostic only
		}
	}

	/** Whether every owned process has exited and stderr has ended. */
	boolean terminated() {
		return this.owned.values().stream().noneMatch(ProcessHandle::isAlive) && !this.errorReader.isAlive();
	}

	/**
	 * Destroy every owned process, force any survivor after the budget, and wait for the
	 * stream readers to end.
	 * @param stdoutReader the thread reading stdout
	 */
	void destroy(Thread stdoutReader) {
		observe();
		var handles = new ArrayList<>(this.owned.values());
		handles.forEach(ProcessHandle::destroy);
		long deadline = System.nanoTime() + CLOSE_BUDGET.toNanos();
		handles.forEach(handle -> await(handle, deadline));
		handles.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
		long forced = System.nanoTime() + CLOSE_BUDGET.toNanos();
		handles.forEach(handle -> await(handle, forced));
		join(stdoutReader, forced);
		join(this.errorReader, forced);
	}

	private static void await(ProcessHandle handle, long deadline) {
		try {
			handle.onExit().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		catch (ExecutionException | TimeoutException ex) {
			// reported through terminated()
		}
	}

	private static void join(Thread thread, long deadline) {
		try {
			thread.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
