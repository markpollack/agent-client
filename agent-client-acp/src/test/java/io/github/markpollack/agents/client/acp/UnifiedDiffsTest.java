/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UnifiedDiffsTest {

	@Test
	void appliesCodexsHunksOnlyForm() {
		assertThat(UnifiedDiffs.apply("first line\nold line\nthird line\n",
				"@@ -1,3 +1,3 @@\n first line\n-old line\n+new line\n third line\n"))
			.isEqualTo("first line\nnew line\nthird line\n");
	}

	@Test
	void appliesSeveralHunksAndKeepsTheLinesBetweenThem() {
		String old = "a\nb\nc\nd\ne\nf\n";
		String diff = "@@ -1,2 +1,2 @@\n-a\n+A\n b\n@@ -5,2 +5,3 @@\n e\n-f\n+F\n+g\n";
		assertThat(UnifiedDiffs.apply(old, diff)).isEqualTo("A\nb\nc\nd\ne\nF\ng\n");
	}

	@Test
	void skipsHeadersAndFillsAnEmptyFile() {
		assertThat(UnifiedDiffs.apply("", "--- /dev/null\n+++ b/x\n@@ -0,0 +1,2 @@\n+one\n+two\n"))
			.isEqualTo("one\ntwo\n");
	}

	@Test
	void honoursNoNewlineAtEndOfFile() {
		assertThat(UnifiedDiffs.apply("a\n", "@@ -1 +1 @@\n-a\n+b\n\\ No newline at end of file\n")).isEqualTo("b");
		assertThat(UnifiedDiffs.apply("a", "@@ -1 +1 @@\n-a\n\\ No newline at end of file\n+b\n")).isEqualTo("b\n");
		assertThat(UnifiedDiffs.apply("a\nb\n", "@@ -1,2 +1 @@\n-a\n-b\n")).isEmpty();
	}

	@Test
	void refusesADiffThatDoesNotMatch() {
		assertThatThrownBy(() -> UnifiedDiffs.apply("x\n", "@@ -1 +1 @@\n-a\n+b\n"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("line 1");
		assertThatThrownBy(() -> UnifiedDiffs.apply("x\n", "no hunks here\n")).hasMessageContaining("no hunk");
		assertThatThrownBy(() -> UnifiedDiffs.apply("x\n", "@@ -5 +5 @@\n-a\n+b\n")).hasMessageContaining("outside");
		assertThatThrownBy(() -> UnifiedDiffs.apply("x\n", "@@ -1 +1 @@\n?x\n"))
			.hasMessageContaining("Not a diff line");
	}

}
