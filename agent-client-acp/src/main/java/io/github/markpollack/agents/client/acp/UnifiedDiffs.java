/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Applies a unified diff of hunks to a text, strictly: every context and removed line
 * must match the text, or the diff is refused. Anything before the first hunk (such as
 * {@code ---}/{@code +++} headers) is skipped, so a full unified diff works as well as
 * Codex's hunks-only form.
 */
final class UnifiedDiffs {

	private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+\\d+(?:,\\d+)? @@.*");

	private final List<String> old;

	private final List<String> result = new ArrayList<>();

	private int cursor;

	private boolean endsWithNewline;

	private char previous = ' ';

	private UnifiedDiffs(String text) {
		this.old = lines(text);
		this.endsWithNewline = text.isEmpty() || text.endsWith("\n");
	}

	/**
	 * @param text the text before the change
	 * @param diff the unified diff
	 * @return the text after the change
	 * @throws IllegalArgumentException if the diff has no hunk, or does not match the
	 * text
	 */
	static String apply(String text, String diff) {
		var patch = new UnifiedDiffs(text);
		boolean sawHunk = false;
		for (String line : lines(diff)) {
			Matcher hunk = HUNK.matcher(line);
			if (hunk.matches()) {
				patch.startHunk(Integer.parseInt(hunk.group(1)), line);
				sawHunk = true;
			}
			else if (sawHunk)
				patch.line(line);
		}
		if (!sawHunk)
			throw new IllegalArgumentException("The diff has no hunk");
		return patch.finish();
	}

	private void startHunk(int start, String header) {
		int target = Math.max(start - 1, 0);
		if (target < this.cursor || target > this.old.size())
			throw new IllegalArgumentException("Hunk starts outside the text: " + header);
		this.result.addAll(this.old.subList(this.cursor, target));
		this.cursor = target;
	}

	private void line(String line) {
		char mark = line.isEmpty() ? ' ' : line.charAt(0);
		String body = line.isEmpty() ? "" : line.substring(1);
		switch (mark) {
			case ' ' -> {
				expect(body);
				this.result.add(body);
			}
			case '-' -> expect(body);
			case '+' -> this.result.add(body);
			case '\\' -> noNewlineAtEnd();
			default -> throw new IllegalArgumentException("Not a diff line: " + line);
		}
		if (mark != '\\')
			this.previous = mark;
	}

	/**
	 * "\ No newline at end of file" after a removed line describes the old text; after an
	 * added or a context line it says the new text ends without a line break.
	 */
	private void noNewlineAtEnd() {
		this.endsWithNewline = this.previous == '-';
	}

	private void expect(String line) {
		if (this.cursor >= this.old.size() || !this.old.get(this.cursor).equals(line))
			throw new IllegalArgumentException("The diff does not match line " + (this.cursor + 1));
		this.cursor++;
	}

	private String finish() {
		this.result.addAll(this.old.subList(this.cursor, this.old.size()));
		if (this.result.isEmpty())
			return "";
		String joined = String.join("\n", this.result);
		return this.endsWithNewline ? joined + "\n" : joined;
	}

	/** The lines of a text, without their line breaks and without an empty last line. */
	private static List<String> lines(String text) {
		if (text.isEmpty())
			return new ArrayList<>();
		List<String> lines = new ArrayList<>(Arrays.asList(text.split("\n", -1)));
		if (lines.get(lines.size() - 1).isEmpty())
			lines.remove(lines.size() - 1);
		return lines;
	}

}
