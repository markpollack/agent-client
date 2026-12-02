# Agent Client 0.90.0

**An asynchronous lifecycle API for running agent CLIs: start a turn, wait, cancel, time out, close, and keep a
recording of every run. Claude Code, Codex and Antigravity run on it today, Claude Code and Codex also as retained
multi-turn sessions, and each run can be recorded through Agent Journal. Junie and every other provider stay supported
on the synchronous route. Also: ACP routes and a Java ACP adapter, Codex through its app server, no Spring AI, and a
Spring-free core.**

Agent Client moves from 0.32.0 to 0.90.0 with this release, the last line of releases before 1.0. The number is 0.90.0,
not 0.9.0, so that it sorts after 0.32.0. Versions do not follow semantic versioning: a deliberate
breaking change moves the major version, and older releases are not maintained. The breaking changes against 0.32.0
are listed below and were checked with japicmp.

## Headline: the lifecycle API

`AgentClient` gains an asynchronous route for providers that implement `AgentExecutionProvider`:

- `AgentClient.create(provider)`, `client.goal(..).runAsync()` and `client.sessions().create(..)` return an
  `AgentExecution` or a retained `AgentSession`;
- `AgentExecution` has `result(..)`, `cancel(..)`, `awaitTermination(..)` and `recording()`;
- closing a client or session confirms that its processes are gone within `cleanupTimeout`, and reports anything it
  could not confirm (`CleanupUnconfirmedException`, `CleanupSnapshot`) instead of hiding it;
- an `ExecutionRecorder` receives one decision per run, including failed, cancelled and timed-out runs, and its delivery
  is reported separately from the outcome (`RecordingSnapshot`).

The synchronous `AgentApi` / `AgentModel` route and every existing provider and starter keep working. `runAsync()` and
retained sessions refuse a legacy `AgentApi` explicitly. See [docs/async-lifecycle.md](docs/async-lifecycle.md).

New modules:

| Module | Published | Contents |
|--------|-----------|----------|
| `agent-client-claude` | yes | `ClaudeClientProvider`: Claude Code on the lifecycle route, one-shot and retained, with native transcript acquisition |
| `agent-client-codex` | yes | Codex on the lifecycle route, one-shot and retained (exact thread resume) |
| `agent-client-antigravity` | yes | Antigravity on the lifecycle route; it declares its native record unqualified |
| `agent-client-journal` | yes | `JournalExecutionRecorder`: writes each run's decision and native record through Agent Journal 2.0 |
| `agent-client-acp` | yes | ACP routes to a named CLI and the Java ACP adapter, with normalized session options (see Added) |
| `agent-client-conformance` | no | Recording conformance rows: fixture providers through the shipped recorder |
| `agent-client-conformance-reader` | no | An independent reader JVM whose only dependency is Journal's |
| `agent-client-tutorials` | no | Compiles and runs the tutorials and how-tos under `docs/examples` |

## Provider scope

| Route | Providers in 0.90.0 |
|-------|--------------------|
| Lifecycle (asynchronous): `runAsync()`, `AgentExecution`, retained sessions | Claude Code and Codex (one-shot and retained); Antigravity (one-shot only) |
| Synchronous: `AgentApi` / `AgentModel` | Claude Code, Codex, Antigravity, Junie, Grok, Amazon Q (Kiro CLI), Qwen Code |
| ACP connection by route (`agent-client-acp`) | Claude Code (Java adapter, official Node adapter), Codex (Java adapter on its app server, official `codex-acp`), Grok (native) |

Codex runs through `codex exec` by default; its app server is a second route, chosen by configuration, on both the
lifecycle and the synchronous route (see Added).

**Junie** is supported in 0.90.0 on the synchronous route over ACP, as it has been since 0.30.0, with its Spring Boot
starter. Junie on the lifecycle route is not part of 0.90.0. The changes below that touch Junie are shared with other
providers: auto-configuration moved, unusable MCP servers refused, ACP 0.83.0, and `session/cancel` on timeout. Grok
and the other synchronous providers keep their 0.32.0 behaviour except for the changes listed below.

## Breaking

- **Gemini CLI, SWE-agent and Amp support are removed.** The modules `agent-gemini`, `gemini-cli-sdk`,
  `agent-starter-gemini`, `agent-swe`, `swe-agent-sdk`, `agent-amp`, `amp-cli-sdk` and `agent-starter-amp` are gone,
  along with `GeminiAgentAutoConfiguration`, `GeminiAgentProperties` (`agent-client.gemini.*`),
  `AmpAgentAutoConfiguration`, `AmpAgentProperties` (`agent-client.amp.*`), and `Provider.GEMINI`,
  `Provider.SWE_AGENT` and `Provider.AMP` in `agent-tck`. Google stopped serving Gemini CLI to individual and Google AI
  Pro/Ultra accounts on 2026-06-18 and moved them to Antigravity CLI; use `agent-antigravity`. SWE-agent was a research
  harness rather than a CLI people build on. Amp is a commercial CLI that was never verified against a live run here.
  The 0.32.0 artifacts stay on Maven Central.
- **Legacy Claude derived tracing (Journal 1.x) is removed.** `ClaudeAgentModel.Builder.traceDir`, `traceContentMode`
  and `archiveTranscript`; the Claude provider fields `phaseCapture`, `inputTokens`, `outputTokens`, `thinkingTokens`,
  `tracePath`, `transcriptPath` (blocking call and `ClaudeAgentSession.prompt`); the properties
  `agent-client.claude.trace-dir`, `trace-content-mode`, `archive-transcript`; and the `agent-claude` dependencies
  `journal-core` 1.10.0 and `claude-code-capture` 1.10.0 are gone. Use `capture(ClaudeCaptureOptions)` / the lifecycle
  acquisition surface and the `reportedUsage`/`totalCostUsd` fields instead. Details:
  [docs/legacy-tracing-removed.md](docs/legacy-tracing-removed.md).
- **No Spring AI dependency.** `AgentOptions`, `AgentResponse`, `AgentGeneration`, `AgentResponseMetadata` and
  `AgentGenerationMetadata` no longer implement Spring AI's `ModelOptions`, `ModelResponse`, `ModelResult`,
  `ResponseMetadata` and `ResultMetadata`; every method stays. No `org.springframework.ai` artifact is on any module's
  classpath, and the build fails if one returns. Code that typed these as Spring AI interfaces needs a source update.
  `agent-model` now declares `reactor-core`, formerly transitive through Spring AI. Every provider's `*AgentOptions`
  class is affected in the same way, because it implemented `ModelOptions` through `AgentOptions`.
- **Spring-free core; advisors use Client's own `Ordered`.** `agent-client-core` no longer depends on `spring-core`, and
  the build fails if any Spring artifact reaches its compile or runtime classpath. `AgentAdvisor` (and so
  `AgentCallAdvisor` and `AgentModelCallAdvisor`) now extends `io.github.markpollack.agents.client.Ordered` instead of
  Spring's `org.springframework.core.Ordered`. `getOrder()`, `HIGHEST_PRECEDENCE`, `LOWEST_PRECEDENCE` and
  `DEFAULT_AGENT_PRECEDENCE_ORDER` keep their values, so advisors that only override `getOrder()` compile unchanged.
  Code that passed an advisor where Spring's `Ordered` is expected, or sorted advisors with Spring's `OrderComparator`,
  needs a source update. A class that implements both `AgentAdvisor` and Spring's `Ordered` must qualify
  `HIGHEST_PRECEDENCE` and `LOWEST_PRECEDENCE`, which both interfaces now declare. The advisor chain sorts with a stable
  plain-Java comparator and keeps its `IllegalArgumentException` null checks.
- **Provider modules are framework-free; their Spring Boot code moved to `agent-client-spring-boot-autoconfigure`.**
  The legacy providers (`agent-amazon-q`, `-antigravity`, `-claude`, `-codex`, `-grok`, `-junie`, `-qwen-code`) no
  longer depend on `spring-boot-autoconfigure` or carry auto-configuration. Their
  `*AgentAutoConfiguration` and `*AgentProperties` classes, `ClaudeHookAutoConfiguration`,
  `ClaudeAgentMcpProperties` and `ClaudePropertyOptionsMapper` keep their package and class names in
  `agent-client-spring-boot-autoconfigure`, so `exclude = ...` and property names are unchanged. The starters are
  unchanged and bring everything as before. An application that used a provider module without its starter and relied
  on its auto-configuration must add the starter (or `agent-client-spring-boot-autoconfigure`).
  `ClaudeHookBeanPostProcessor` moved from `io.github.markpollack.agents.claude.annotation` to
  `io.github.markpollack.agents.claude.autoconfigure`; the hook annotations stay in `agent-claude`. `agent-launcher`
  declares `logback-classic` and `jul-to-slf4j` directly instead of `spring-boot-starter-logging`, which only grouped
  them. The build now fails if any module other than the Spring Boot integration and the starters depends on Spring
  outside test scope.
- **MCP servers a provider cannot use are refused** (`90f37a9f`). On the ACP route (Grok, Junie) configured MCP servers
  were silently dropped. They are now sent in `session/new`: stdio servers always, HTTP and SSE servers when the agent
  advertised that transport. A server whose transport the agent did not advertise is refused with
  `UnsupportedOperationException` before any session opens; the blocking call reports it as an error response.
- **ACP 0.83.0; terminal no longer advertised** (`a17b04e9`, `df1e55dc`, `5672d2d1`). `agent-acp` moves from ACP Java SDK 0.17.0 to 0.83.0 and
  depends on `acp-json-jackson2`. The client no longer advertises the `terminal` capability, which it never served. The
  working directory is sent as an absolute path, and the run timeout also bounds `session/prompt`.

## API check against 0.32.0 (japicmp)

japicmp 0.23.1 compared every module published as 0.32.0 (32 jars) with this release, with each version's full
classpath. It reports 32 changes that are both binary- and source-incompatible, in 14 modules. All of them are the
intended removals above:

- **Spring AI interfaces removed** (18 classes in 13 modules): `AgentOptions`, `AgentResponse`, `AgentGeneration`,
  `AgentResponseMetadata`, `AgentGenerationMetadata`, `DefaultAgentOptions`, the provider options classes
  (`AmazonQ`, `Amp`, `Antigravity`, `Claude`, `Codex`, `Gemini`, `Grok`, `Junie`, `QwenCode`, `Swe`) and
  `PortableAgentOptions` / `PortableMcpAgentOptions` in `agent-tck`.
- **Spring `Ordered` removed** from `AgentAdvisor`, `AgentCallAdvisor` and `AgentModelCallAdvisor`.
- **Legacy Claude tracing removed:** `ClaudeAgentModel.Builder.traceDir`, `traceContentMode` and `archiveTranscript`, and
  the matching getters and setters on `ClaudeAgentProperties`.
- **Gemini workspace MCP helpers removed:** `CLITransport.writeMcpSettings` and `cleanupMcpSettings`.

That run predates the removal of the Gemini, SWE-agent and Amp modules (see Breaking). Their entries above are
superseded by the removal of the whole module.

The other 18 published modules reported no incompatible change in that run. A recheck of
`agent-client-spring-boot-autoconfigure` on 2026-11-17 found one change made after it, with Spring Boot 3.5 support
(`7051158e`). The change is binary- and source-incompatible:

- **`DeprecatedPropertyMigrator` implements `org.springframework.boot.env.EnvironmentPostProcessor`**, the type that
  Spring Boot 3.5 and 4 both load, in place of Spring Boot 4's `org.springframework.boot.EnvironmentPostProcessor`. It
  is registered through `spring.factories`, so applications are unaffected. Only code that refers to it as Boot 4's
  type needs a change.

One later change, with the Codex app-server route (`ca458060`), changes a signature that existed in 0.32.0:

- **`CodexAgentAutoConfiguration.agentModel` takes an `ObjectProvider<AppServerApprovalHandler>`** as a fourth
  parameter. Spring calls this bean method, so applications are unaffected. Only code that calls it directly needs a
  change.

The other changes since that run add types and methods only.

japicmp checks signatures only. The behaviour changes above (refused MCP servers, ACP capabilities)
and the Claude setting sources below are listed by hand.

## Compatibility

Against 0.32.0:

- **A timed-out ACP turn is stopped with `session/cancel`** (Grok, Junie). At the run's timeout Client now sends
  `session/cancel`, as ACP intends, and waits for the agent's answer, normally stop reason `cancelled`, before it closes
  the connection. The SDK's prompt timeout ends the turn 10 s later if the agent does not answer. Before, the timeout
  only disposed the request; its `$/cancel_request` went out asynchronously and was lost in about a third of runs, so
  the agent never learned that its turn was cancelled.
- **Claude recordings state the SDK version that ran.** The capture's `launch_settings.sdk_version` now comes from the
  loaded Claude Agent SDK jar: its Maven metadata, or else its manifest. Before, it was a fixed `1.8.0-SNAPSHOT`
  whatever SDK was on the classpath. A test now fails the build if any file under a module's `src/main` names a
  `-SNAPSHOT` version.
- **Claude setting sources reach the CLI when set.** `ClaudeAgentOptions.settingSources`, and the new
  `ClaudeClientProvider.Builder.settingSources(..)`, are now passed to Claude Code as `--setting-sources`. Before, the
  option was ignored and the CLI always loaded every source (user, project and local settings, including the
  workspace `CLAUDE.md`), despite documentation saying nothing loaded. Once set, exactly those sources load, and an
  empty list loads none. Left unset, the CLI's default is unchanged. This changes behaviour only for code that set the
  option. Client passes the flag itself, as an extra CLI argument, and leaves the SDK's own `settingSources` unset, so the flag is sent once. Claude Agent SDK 1.9.0 now also sends `--setting-sources ""` for an explicitly empty list.
- **The Codex Spring Boot auto-configuration honours `executable-path`** when it creates its client. Before,
  the path reached only the agent options, and an application whose CLI was not on `PATH` failed to start.
- **Released dependencies:** Claude Agent SDK 1.9.0, Agent Sandbox 1.0.0, Agent Journal 2.0.0 (`agent-client-journal`) and
  ACP Java SDK 0.83.0; the legacy Journal 1.x capture stays at 1.10.0.
- **Amazon Q no longer requires a `Sandbox` bean.** With Spring Boot, its agent takes a `Sandbox` bean
  when the application defines one, as the other providers do. Before, an application without a `Sandbox` bean failed
  to start.
- Public interfaces `AgentClient`, `AgentClient.AgentClientRequestSpec` and `AgentClient.Builder` gained methods with
  defaults, so implementations compiled against 0.32.0 keep working; the lifecycle-only options refuse explicitly.

Only for code written against the 0.32.1 development snapshots (the lifecycle route is new since 0.32.0):

- **The lifecycle provider modules have their own packages.** `agent-client-claude`, `agent-client-codex` and
  `agent-client-antigravity` moved from `io.github.markpollack.agents.claude`, `.codex` and `.antigravity`, which they
  shared with the legacy providers, to `io.github.markpollack.agents.client.claude`, `.client.codex` and
  `.client.antigravity`. For example, `ClaudeClientProvider` is now
  `io.github.markpollack.agents.client.claude.ClaudeClientProvider`; update the imports. The shared packages broke the
  Java module system and Quarkus dev and test mode, where the two jars can load in different class loaders. Six
  `agent-claude` classes that the Claude lifecycle module uses are now public and marked internal: `CaptureFiles`,
  `ClaudeCaptureSession`, `ClaudeCliOptionsMapper`, `ClaudeExecutionResult`, `ClaudeNativeArchive` and
  `ClaudeWireCapture`. They are not a supported API.
- Closing a Client or session no longer refuses a recording still to be delivered. Close drains it within the cleanup
  budget (`cleanupTimeout`, 10 s by default), so a caller that cancels or abandons a run and closes at once still gets its
  archive. A recording that outlasts the budget is reported by close as unconfirmed cleanup (`recorder-executor`) and
  finishes afterwards.
- `SessionSnapshot` gained a `diagnostics` component (the five-argument constructor is kept): a closed session reports the
  provider's recording diagnostics, such as the Codex thread-manifest outcome.
  Record patterns deconstructing `SessionSnapshot` with five components need a source update (six components now).
- The Micronaut `CodexLifecycleFactory.codexClientProvider` takes the `ApplicationContext` as its last parameter, from
  which it reads `route` and an optional `AppServerApprovalHandler` bean. Micronaut calls it, so applications are
  unaffected.
- `RecordingSnapshot` gained a `nativeRecording` component (the seven-argument constructor is kept), which changes its
  record deconstruction shape and `equals`. Record patterns with seven components need a source update (eight now).

## Added

- **Spring Boot 3.5 and 4.** The Spring Boot integration and starters work on Spring Boot 3.5 and 4. The release gate runs the
  integration's tests on 3.5.16 as well as on the 4.1 line the build uses. `DeprecatedPropertyMigrator` registers as
  `org.springframework.boot.env.EnvironmentPostProcessor`, the type both lines load.

- **Micronaut and Quarkus integrations.** `agent-client-micronaut` (Micronaut platform 4.10.20, core 4.10.30), and the
  Quarkus extension `agent-client-quarkus` with `agent-client-quarkus-deployment` (Quarkus 3.40.1). Each provides an
  `AgentClient.Builder` bean for the application's `AgentApi`, a new builder per injection point as in the Spring Boot
  integration. Each also provides the lifecycle providers whose module is on the classpath and that are enabled:
  `agent-client.lifecycle.<claude|codex|antigravity>.enabled=true`, with `working-directory`, `executable`,
  `acquisition-directory` with `cli-version`, and `sandbox` (Codex and Antigravity). In Quarkus, `enabled` is a
  build-time property. Both import the Jackson BOM ahead of their framework BOM, since both frameworks manage Jackson
  2.21.x, below 2.22.3.

- **ACP routes and the Java ACP adapter (`agent-client-acp`).** `AcpRoutes.connect(AcpRouteRequest)` returns an ACP
  connection to a named CLI: an initialized `AcpSyncClient` with one session already started. The route can be
  `NATIVE` (stdio to an ACP CLI, such as `grok agent stdio`), `OFFICIAL_ADAPTER` (`npx` with
  `@agentclientprotocol/claude-agent-acp@0.113.0` or `@agentclientprotocol/codex-acp@2.12.1`) or `JAVA_ADAPTER` (in
  the JVM over the SDK's `InMemoryTransportPair`, with no adapter process), and is tried in the caller's order.
  - **Normalized session options.** `AcpSessionOptions` carries extra instructions, whether the operator's own CLI
    settings apply, and whether to ask before acting. Each is mapped to the chosen route's form; for the Claude Node
    adapter, for example, that is `_meta.systemPrompt.append`, `_meta.claudeCode.options.settingSources` and
    `session/set_mode`.
  - **Refusal, not silence.** A route that cannot honour a set option is skipped with its reason, and if none is left
    the connection is refused before any session starts. Native CLIs and `codex-acp` have no verified mapping yet, so
    any set option refuses them.
  - **Permissions.** Permission requests reach the caller with the tool named in `toolCall.name`. Without a handler,
    nothing is approved.
  - **The Java adapter.** `AgentClientAcpAgent` serves Agent Client's providers as an ACP agent. `ClaudeAcpBackend`
    serves Claude Code through the Java Claude SDK, and `CodexAcpBackend` serves Codex through its app server. Each
    ACP session is one retained Agent Client session. Progress streams as message chunks and tool calls. Claude
    Code's pre-tool-use hook and Codex's approvals become `session/request_permission`, and the provider waits for
    the client's answer.
  - **One property chooses the CLI** (`dac5102a`). `AcpRouteSettings` reads `agent-client.acp.cli` (`claude`, `codex`
    or `grok`), `agent-client.acp.routes`, `extra-instructions`, `operator-settings` and `ask-before-acting`, the same
    names in Spring Boot (`AcpRouteAutoConfiguration`), Quarkus (`AcpRouteProducer`) and Micronaut
    (`AcpRouteFactory`); `settings.request()` returns a filled `AcpRouteRequest.Builder`. Switching from Claude Code to
    Codex is `agent-client.acp.cli=codex`. Codex on the Java adapter takes `CodexSettings` (model, reasoning effort,
    executable) from the same `agent-client.codex.*` names the synchronous provider uses.
  - **`operatorSettings(false)` on Codex** keeps `~/.codex/config.toml` out as far as Codex 0.166.0 allows, through
    `codex app-server -c` overrides: model and effort, MCP servers (disabled by name), apps and plugins, project docs
    and service tier. Codex's global `AGENTS.md` and exec-policy rules still apply.
  - **The client's session `_meta` and its caller reach the agent** (`f69775d8`). `AcpRouteRequest.sessionMeta(..)`
    is merged key by key with the route's own options (a conflicting key refuses the route, naming it), and
    `caller(..)` goes in `session/new` and with each prompt; a prompt's own caller wins for its turn.
  - **Caller and cancel through the Java adapter** (`f69775d8`, `7abb3ecf`). Every permission request carries the
    turn's caller. `AcpRouteConnection.prompt(text, caller, CancellationSignal)` and `cancel()` end a turn with stop
    reason `cancelled`, and the session stays usable for the next prompt.
  - **Permission requests show what is about to be written** (`bce2f190`). A Codex file change arrives as an ACP
    `diff` per file with its location, and `rawInput` is plain maps, lists and strings, readable by a Jackson 2 or 3
    client.
  - **Asking before acting leaves reads alone** (`bce2f190`, `895f3f89`). On the Claude Java route, `Read`, `Glob`,
    `Grep` and `LS` inside the working directory are not asked about, as in Claude Code's default mode. On the Codex
    Java route, `askBeforeActing(true)` runs Codex read-only with approval policy `on-request`: it reads without
    asking and asks before every write. Codex's read-only sandbox also reads outside the working directory without
    asking.
  - **Parity.** The ten provider parity scenarios pass on all four Claude Code and Codex routes, and
    `NormalizedBehaviourIT` checks the options by what the agent does. Both are live and run on demand.
- **Codex through its app server.** `CodexRoute.APP_SERVER` reaches Codex through `codex app-server`, OpenAI's
  JSON-RPC protocol over stdio, which is not ACP. `codex exec` stays the default.
  - **Configuration:** `CodexClientProvider.builder().route(..)` and `.approvals(handler, "untrusted" | "on-request")`,
    `CodexAgentOptions.builder().route(..)`, `agent-client.codex.route=app-server` (Spring Boot) and
    `agent-client.lifecycle.codex.route=app-server` (Quarkus, Micronaut). An `AppServerApprovalHandler` bean answers
    approvals.
  - **Sessions:** a retained session keeps one process and one thread across turns, and resumes the thread in a new
    process after a crash.
  - **Approvals:** commands, file changes and permission requests go to the handler, and are declined when there is
    none.
  - **Per-thread MCP servers:** stdio and streamable HTTP.
  - **Pinned protocol:** the transport, `CodexAppServer` in `codex-cli-sdk`, is checked against the protocol schema
    that codex-cli 0.166.0 generates.
- **More in lifecycle progress events.** Claude Code `PROGRESS` events carry the assistant's `text` and the
  `toolNames` it calls. Codex app-server events carry `itemType`, an agent message's `text`, and a command's
  `command`. Existing fields are unchanged.
- Codex retained sessions resume the exact emitted thread with a replacement process per turn; per-turn originals and a
  thread-level manifest (`journal-codex-retained-generation/1`).
- Claude fresh-start observation capture (`ClaudeClientProvider.Builder.freshTranscript`) producing
  `journal-retained-fresh-generation/1` with the ordered observation journal.

## Known qualification gaps

These gaps are documented rather than closed. They are tracked on the project roadmap.

- **Claude fresh-start capture is NOT fully qualified.** It ships under a promotion exception for development snapshots.
  One real two-turn Claude 2.1.316 run was observed; Journal's frozen text-turn profile could not qualify the native
  record shape, and acceptance rests on Journal's successor fresh profile with **exhaustive identity INCOMPLETE**: the
  observer's same-session scan of the native projects root is capped at directory depth 3 (deeper directories are counted
  as skipped, 168 in the observed run), so it does not prove the chosen session id is unique below that depth.
- **Recorded `freshStart.launchArgv` may be truncated.** The observed argv comes from `ProcessHandle.Info.arguments()`,
  which on JDK 21 stops at the first empty argument (for example `--tools ""`); flags after it are not recorded. The
  native `system init` and transcript records still carry `permissionMode`. The SDK-built argv is not yet recorded
  alongside the observed one.
- **Codex retained sessions are native-observed once:** one two-turn run on codex-cli 0.166.0 decided the resume
  identity, usage-scope and settings rules; the three-turn case and other CLI versions are fixture-qualified only.
- **The Codex app server is experimental in codex-cli 0.166.0, and it loads the operator's Codex configuration.**
  Unlike `codex exec --ignore-user-config`, it has no flag to skip `~/.codex/config.toml`, so the operator's own MCP
  servers and settings apply on that route unless `operatorSettings(false)` is set on the ACP route layer, which
  overrides what Codex 0.166.0 lets it override (see Added); the global `AGENTS.md` and exec-policy rules still apply.
  The route has no native capture or Journal recording.
- **ACP option mappings are verified for the Claude routes and the Codex Java route only.** Set options refuse native
  CLIs and `codex-acp`. The Java adapter's parity and behaviour suites run on the existing `claude` and `codex` logins
  and run on demand, not as part of the build.
- **No hosted live-CLI qualification.** No credentialed smoke or parity test runs automatically; the live suites are
  run on demand against local CLI logins.
