# Agent Client Agent Instructions

Agent Client is a portable Java API, with optional Spring Boot integration, for invoking
autonomous agentic CLIs (Claude Code, Codex, Gemini CLI, Grok, Antigravity, ACP agents and others).
This public repository owns code, tests, Maven builds, releases and public documentation.

## AI Development Laws

> Reality first. Evidence sufficient to trust it. Infrastructure only when necessary.

1. **Maintain Contact With Reality.** Prefer the shortest credible path to observing real application behavior and completing the assigned engineering objective. Use established development environments, dependencies, tools and workflows unless the objective specifically requires isolation. Treat reproducibility and evidence integrity as constraints on the assigned work. Distinguish apparatus failure from failure of the engineering objective. Do not spend more effort perfecting the apparatus than learning from the experiment.
2. **Objective Is Sovereign.** The assigned objective, acceptance criteria and scope govern the work. Do not substitute infrastructure improvements or unrelated engineering for the requested outcome.
3. **Discovery Is Not Authorization.** Discovering an unrelated problem does not authorize fixing it. Report it or request authorization when necessary.
4. **Do Not Confuse Measurement With the Objective.** Measurement, recording, qualification and evaluation support real engineering work. Their failures must not automatically invalidate independently established results or trigger unrelated infrastructure projects.
5. **Stop When Done.** Once the authorized objective and acceptance criteria are satisfied, report the result and stop. Do not add speculative hardening or new work.

The shortest credible path must satisfy the actual acceptance contract, required tests, honest evidence, pinned experimental inputs and safety requirements. Experimental isolation and independent evaluation apply where the owning contract requires them.

Use the shared `~/.m2/repository`. For missing Maven release artifacts, investigate the established dependency installation procedure and the exact missing coordinates. Create a private Maven repository only when the acceptance contract requires one: one per task, deleted before finishing.

## Steward

Planning, design, roadmap and decisions live in the private steward at
`/home/mark/projects/agent-client-steward`; read its `BINDING.md` before planning or executing work.
Do not copy private planning, roadmap, checkpoint or dirty-tree state into public files.

## Build and test

Java 21. Use `./mvnw`, never `mvn`. The normal gate is `./mvnw clean verify`. Run
`./mvnw spring-javaformat:apply` before every commit; the format check is bound to `validate`, so a
violation fails the build before compilation. Live provider tests (`*IT`, tagged `live`) run only
under the opt-in `failsafe` profile and need installed, authenticated CLIs, e.g.
`./mvnw -pl agent-models/agent-claude -am -Pfailsafe -Dit.test=ClaudeAgentMcpIT -Dfailsafe.failIfNoSpecifiedTests=false verify`.
Target a single IT rather than the whole live suite, and keep live qualification separate from the
normal result. Use the shared `~/.m2/repository`; do not copy it or select a private cache
for ordinary development, even when an older command does so. Use a separate writable repository
only when the acceptance contract requires it. A Maven 3.9+ scratch head with the shared tail can
isolate writes but still consumes locally installed artifacts. Clean remote-resolution proof needs
one empty repository per task with no shared tail. Remove task caches after retaining required
reports, dependency listings, checksums and any irreplaceable inputs.

## Modules

- `agent-models/agent-model`: `AgentApi` SPI, options, responses, optional `AgentSession` and
  `AgentSessionRegistry`, portable `McpServerDefinition` and catalog.
- `agent-client-core`: `AgentClient` facade, advisors, MCP-name resolution, response accessors.
- `agent-models/agent-<x>`: per-provider model adapters, options and auto-configuration;
  `agent-acp` is the shared ACP lifecycle. `agent-tck` holds contract support.
- `provider-sdks/<x>-cli-sdk`: native CLI clients and command construction. Claude uses the external
  `claude-code-sdk`; ACP providers use the external `acp-core`.
- `agent-starters`, `agent-client-spring-boot-autoconfigure`, `agent-launcher`, `agents/*`: optional
  application integration and examples.

## Architecture

Layers: `AgentClient` facade, `AgentApi` SPI, `XAgentModel` adapter, `provider-sdks` client over a
zt-exec `CLITransport`. Capture is provider-specific: Claude blocking calls expose a sealed source acquisition through
`ClaudeAcquisition.from(AgentResponse)` for Journal assembly; legacy providers may still attach
PhaseCapture metadata, with facade convenience access. Do not infer capture parity for streaming
or retained sessions. Conversational sessions are an optional capability: Agent Client owns provider conversation open, prompt, resume where supported,
active-turn cancellation, close, event streaming and translation of session-scoped
`McpServerDefinition` values. Providers that lack a capability must reject it explicitly.

## Hard rules and invariants

- All process execution uses zt-exec; never `ProcessBuilder` or `Runtime.exec()`.
- A provider is three layers: `provider-sdks/<x>-cli-sdk`, `agent-models/agent-<x>`,
  `agent-starters/agent-starter-<x>`. Keep `buildCommand` static and package-private and assert the
  argv in tests; asserting the options object proves nothing about the command line.
- Provider modules may depend on agent-journal capture modules; `agent-models/agent-model` and
  `agent-client-core` may not. They stay journal-free so the API works from plain Java.
- The application owns provider selection, its tool registry, Java callbacks, embedded MCP endpoint
  and workflows. Do not add `LocalTool`, callback registration, a tool bridge or Spring domain
  knowledge here. Adapters never choose themselves or fall back to another provider.
- Keep provider process and resume details behind the provider API. Prove behavior with adapter
  tests and live round trips; configuration acceptance alone is insufficient.
- Follow `/home/mark/projects/agento-forge/guides/java-library-quality.md`. Customized source
  license: see `LICENSE`. Commit messages carry no AI attribution.

## Docs

- Documentation: https://lab.pollack.ai/projects/agent-client (architecture, provider guides,
  configuration reference, tutorials, migration notes).

## When the preferred path hits a separate defect

If the preferred path in a work order runs into a defect outside its scope, aim for the smallest change that can ship
with the full gate green:

1. Where a quick check can establish it, check whether the defect also occurs on the baseline.
2. If a smaller change still meets the work order's acceptance criteria and passes the full gate, continue within the
   existing authorization, and record the separate defect with its owning repository.
3. Bring the Owner a decision instead if proceeding would change the acceptance criteria, weaken the gate, or expand
   the work into another repository.
