# Codex one-shot and retained lifecycle

`agent-client-codex` adapts `codex exec` to `AgentClient`'s asynchronous lifecycle. A one-shot execution runs one fresh process. A retained session (`client.sessions().create(...)`) keeps the exact thread identity emitted by the first turn's `thread.started` and runs each later turn as a replacement process on the CLI's documented `codex exec resume <thread_id> ... -- -` route, with the new goal on stdin; no earlier prompt is replayed and no flag is invented. It preserves the legacy `CodexAgentModel` and SDK entry points. Capture works at any Codex CLI version on the exec route: pass the version you observed to `acquisitionDirectory(...)`. It is recorded, not gated: it names the acquisition profile (`codex-cli-<version>-exec-stdio-rollout`) and must match the native rollout's `cli_version`. Deterministic subprocess tests establish the adapter behavior, not live provider qualification. One native two-turn probe observed that `thread.started` is re-emitted on resume and that turn 2's `turn.completed.usage` is the thread total ([archive guide](../docs/codex-archive.md)); native honouring of the global sandbox/approval/`-C` flags on resume remains unverified.

```java
var provider = CodexClientProvider.builder()
    .codexPath("/absolute/path/to/codex")
    .workingDirectory(workspace)
    .acquisitionDirectory(captures, observedCliVersion)   // e.g. from `codex --version`
    .build();
try (var client = AgentClient.builder(provider)
        .defaultWorkingDirectory(workspace)
        .defaultTimeout(Duration.ofMinutes(3))
        .build()) {
    var execution = client.goal("Describe this workspace").runAsync();
    var response = execution.result();
    var termination = execution.awaitTermination(Duration.ofSeconds(5));
}
```

The child receives the effective request working directory, explicit sandbox and noninteractive approval flags, `--no-daemon`, `exec --ignore-user-config --json`, and the exact UTF-8 goal through stdin (`-- -`). The default sandbox is read-only. `sandbox(...)` explicitly selects another native sandbox; `skipGitCheck(true)` is optional. Existing local authentication is used. The adapter neither copies credentials nor changes shared configuration. User rules remain enabled. Model, effort, environment and timeout come from `AgentOptions`.

Cancellation targets the one owned invocation with either interruption flag, even after a successor turn starts. Client deadline arbitration and bounded observed-process/reader cleanup are separate from the provider's reported result. Cleanup tracks the direct process and observed descendants; it does not certify process-group containment or rule out escaped children. Provider rule for retained history: any turn that does not end with a parsed successful `turn.completed` (cancellation, deadline, transport failure, `turn.failed`, identity mismatch, truncated stdout) quarantines the thread; the next `prepare` fails with `SETUP_FAILED` and closing the session is the only exit. A cancelled process does not by itself prove the native history is safe to resume. There is no replay, cross-handle history loading or native progress capability; response metadata carries `turnIndex`, `identitySource` (`stdout` or `resume-argv`) and `resumedThread`. Unsupported portable max-turn, schema, system-instruction, MCP, extra-option and interactive approval requests fail explicitly before launch. No hard dollar cap or internal model-turn bound is claimed. Reported token usage is retained as source observations; no price or missing quantity is inferred.

To archive a one-shot turn, configure `JournalExecutionRecorder` from `agent-client-journal`: the turn seals a typed `NativeGeneration` and the recorder qualifies it under `client-terminal-codex-exec/1`. A custom recorder that does not take generations can still override `prepare(decision, evidence)`. `evidence.get("codexAcquisition")` supplies a `CodexAcquisition`; `writeManifest(decision)` freezes the exact owning decision/session attribution. This optional recording lane runs after result acceptance. A plain decision function does not request source materialization. Keep the original decision and manifest bytes for Journal's independent qualifier and final archive attachment. Acquisition completeness is distinct from Journal acceptance. Once the recording lane has sealed the generation, `execution.recording().evidence().fullRecord()` names the sealed manifest (URI, acquisition profile, SHA-256), also when the execution failed or the recorder did not attach the sources; the manifest carries argv, exit status, observed processes and the stdin/stdout/stderr sources. It is diagnostic evidence, not Journal qualification, and it is absent if the client closes before the lane runs, so wait for termination and a terminal recording delivery before closing.

For a retained session each turn seals its own process originals; the native rollout is re-selected by exact `-<thread_id>.jsonl` suffix and the earlier turn's sealed bytes must be an unchanged prefix (`native_prefix_before`/`native_prefix_after`, `native_records`, `cumulative_usage` and `wire_usage` in the manifest template). A forked thread or a changed prefix leaves the acquisition incomplete. Original stdin, stdout and stderr are captured independently before decode or redaction, with a 4 MiB retained limit per stream. Overflow remains explicit; truncated stdout cannot produce a successful response. Native rollout acquisition is bounded to 16 MiB and a 20,000-entry inventory. It selects only a new exact-thread filename whose session metadata matches the observed stdout identity, cwd, CLI version and exec route. Preexisting, ambiguous, missing, symlinked or mismatched sources remain incomplete. There is no latest-file fallback. Use `nativeSessionsDirectory(...)` when the native session root differs. Natural EOF and observed byte totals remain distinct from forced closure. Source files may contain sensitive task data; choose an application-owned private capture directory.

## The app-server route

`CodexClientProvider.builder().route(CodexRoute.APP_SERVER)` reaches Codex through `codex app-server`, OpenAI's JSON-RPC
protocol over stdio, the one its IDE extension uses. It is not ACP. Codex marks it `[experimental]`. `exec` stays the
default, and nothing above changes for it.

```java
var provider = CodexClientProvider.builder()
    .route(CodexRoute.APP_SERVER)
    .workingDirectory(workspace)
    .sandbox(SandboxMode.WORKSPACE_WRITE)
    .approvals(request -> askAPerson(request), "untrusted")   // optional
    .build();
try (var client = AgentClient.builder(provider).build()) {
    var session = client.sessions().create(s -> s.workingDirectory(workspace)
        .options(DefaultAgentOptions.builder().autoApprove(false).build()));
    session.goal("Add a test for the parser").onEvent(System.out::println).runAsync().result();
    session.goal("Now run it").runAsync().result();     // same process, same thread
}
```

What the route adds:

- **A session kept across turns.** One `codex --no-daemon app-server` process per session holds one thread
  (`thread/start`). Each turn is a `turn/start` on that thread. If the process dies, the next turn starts a new one and
  resumes the thread by id (`thread/resume`); nothing is replayed, and the reconnect is reported in the session's
  diagnostics. `providerReference()` carries the thread id.
- **Streaming.** Every notification for the turn reaches `onEvent` as a `PROGRESS` event: `messageType` (for example
  `item/started`, `item/completed`, `turn/completed`) and, for items, `itemType`.
- **Approvals.** With auto-approve off, Codex asks before commands, file changes and extra permissions, and each
  request goes to the `approvals(...)` handler as an `AppServerApprovalRequest`: kind, tool name (`shell`,
  `apply_patch`, `permissions`), command, working directory, reason and the original parameters. The handler runs on
  its own virtual thread and may block while a person decides; it answers `ACCEPT`, `ACCEPT_FOR_SESSION`, `DECLINE` or
  `CANCEL`. Auto-approve off without a handler is refused before any process starts. A request with no handler, a
  handler that throws, or a null answer is declined, never approved. `askOn` is `untrusted` (ask for everything not
  known safe) or `on-request` (ask when the model requests it).
- **Per-thread MCP servers.** Stdio and streamable HTTP servers from `AgentOptions` are registered for the thread
  only, as `config.mcp_servers`; nothing is written to the user's Codex configuration.
- **Instructions and schema.** System instructions become the thread's developer instructions. A JSON schema
  constrains each turn's final message.

What it does not do: native capture and Journal recording (the route reports `CaptureAcquisition.UNAVAILABLE`),
cross-handle thread loading after a restart, max turns, provider extras and SSE MCP servers (all refused before
launch). Unlike `exec --ignore-user-config`, the app server has no flag to skip the user's `~/.codex/config.toml`, so
the operator's own MCP servers and settings load too. Cancellation sends `turn/interrupt`; if the turn has not ended
within ten seconds, the process is closed and the next turn resumes the thread in a new one.

The transport is `CodexAppServer` in `codex-cli-sdk`. It is checked against the protocol schema that
`codex app-server generate-json-schema` emits for the pinned version (`AppServerProtocol.PINNED_CODEX_VERSION`,
0.166.0); the pinned files are under `provider-sdks/codex-cli-sdk/src/test/resources/codex-app-server-schema/`. The
blocking `CodexAgentModel` takes the same route through `CodexAgentOptions.builder().route(CodexRoute.APP_SERVER)`.
Configuration: Spring Boot `agent-client.codex.route=app-server` (an `AppServerApprovalHandler` bean answers
approvals), and Quarkus or Micronaut `agent-client.lifecycle.codex.route=app-server`.
