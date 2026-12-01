/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import io.github.markpollack.agents.codexsdk.types.SandboxMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How ask-before-acting maps to Codex's sandbox and approval policy on the Java adapter
 * route.
 */
class CodexAccessTest {

	@Test
	void askingBeforeActingReadsFreelyAndAsksForEveryWrite() {
		var options = AcpSessionOptions.builder().askBeforeActing(true).build();
		assertThat(CodexAcpBackend.sandbox(options)).isEqualTo(SandboxMode.READ_ONLY);
		assertThat(CodexAcpBackend.askOn(options)).isEqualTo("on-request");
		assertThat(new CodexAcpBackend().options(java.nio.file.Path.of("/w"), options).isAutoApprove()).isFalse();
	}

	@Test
	void withoutAskingNothingChanges() {
		for (var options : new AcpSessionOptions[] { AcpSessionOptions.defaults(),
				AcpSessionOptions.builder().askBeforeActing(false).build() }) {
			assertThat(CodexAcpBackend.sandbox(options)).isEqualTo(SandboxMode.WORKSPACE_WRITE);
			assertThat(new CodexAcpBackend().options(java.nio.file.Path.of("/w"), options).isAutoApprove()).isTrue();
		}
	}

}
