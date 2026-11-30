/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.codex;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Whether live Codex runs can authenticate, and how. The answer comes from
 * {@code codex login status}, not from the environment: an {@code OPENAI_API_KEY} that
 * happens to be set does not mean Codex uses it.
 */
final class CodexLiveGate {

	private CodexLiveGate() {
	}

	/** Whether Codex reports a login of any kind. */
	static boolean available() {
		return status().isPresent();
	}

	/**
	 * The model for live parity: {@code -Dcodex.parity.model} when given; otherwise
	 * {@code gpt-5.4-mini} when Codex is logged in with an API key, and the account's
	 * default model on a ChatGPT login, which does not offer {@code gpt-5.4-mini}.
	 */
	static String model() {
		String configured = System.getProperty("codex.parity.model");
		if (configured != null && !configured.isBlank())
			return configured;
		return status().filter(text -> text.contains("ChatGPT")).isPresent() ? null : "gpt-5.4-mini";
	}

	private static Optional<String> status() {
		try {
			Process status = new ProcessBuilder("codex", "login", "status").redirectErrorStream(true).start();
			String text = new String(status.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			return status.waitFor(20, TimeUnit.SECONDS) && status.exitValue() == 0 ? Optional.of(text)
					: Optional.empty();
		}
		catch (java.io.IOException ex) {
			return Optional.empty();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return Optional.empty();
		}
	}

}
