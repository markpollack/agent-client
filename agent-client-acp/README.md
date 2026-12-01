# ACP routes and the Java ACP adapter

`agent-client-acp` gives you an ACP connection to a named CLI in one call. Below that call, the route doesn't matter:

| Route | What runs | CLIs |
|---|---|---|
| `NATIVE` | stdio to the CLI itself | Grok (`grok agent stdio`), or any `AcpCli` you define |
| `OFFICIAL_ADAPTER` | stdio to the CLI's official ACP adapter, through `npx` | Claude Code (`@agentclientprotocol/claude-agent-acp@0.113.0`), Codex (`@agentclientprotocol/codex-acp@2.12.1`) |
| `JAVA_ADAPTER` | Agent Client's Java ACP adapter in the JVM, over the SDK's `InMemoryTransportPair`; there is no adapter process, but the CLI still runs as its own process | Claude Code (Java Claude SDK), Codex (its app server) |

```java
try (var claude = AcpRoutes.connect(AcpRouteRequest.builder("claude")
        .routes(AcpRoute.JAVA_ADAPTER, AcpRoute.OFFICIAL_ADAPTER)   // tried in this order
        .workingDirectory(workspace)
        .options(AcpSessionOptions.builder()
            .extraInstructions("You handle insurance claims.")
            .operatorSettings(false)
            .askBeforeActing(true)
            .build())
        .sessionUpdates(notification -> forward(notification.update()))
        .permissions(request -> askAPerson(request))   // request.toolCall().name() names the tool
        .build())) {
    claude.prompt("Summarise claim 42");
    // claude.client() is the initialized AcpSyncClient, for anything else
}
```

## Normalization

You set the portable options once, and each route maps them to its own wire form. An option left unset keeps the
route's default. If a route can't honour a set option, the route is skipped with its reason; if no route is left, the
connection is refused before any session starts. A set option is never silently ignored.

| Option | Claude, official Node adapter | Claude, Java adapter | Codex, Java adapter |
|---|---|---|---|
| Extra instructions | `_meta.systemPrompt.append` | appended system prompt | developer instructions |
| Keep the operator's settings out | `_meta.claudeCode.options.settingSources: []` (`true` gives `["user","project","local"]`) | `--setting-sources ""` (`true` gives `user,project,local`) | kept out of the thread as far as the app server allows (below) |
| Ask before acting | `session/set_mode` `default` (`false` gives `bypassPermissions`) | auto-approve off, plus a pre-tool-use hook bridged to `session/request_permission`; as in Claude Code's default mode, Read, Glob, Grep and LS inside the working directory are not asked about | auto-approve off; the thread runs in Codex's read-only sandbox with approval policy `on-request`, so reads run without asking and every write escalates to a Codex approval bridged to `session/request_permission` (a patch with its ACP diff, a shell command with its command line). The read-only sandbox lets reads outside the working directory too |
| Permission requests name their tool | `toolCall.name`, or else `_meta.claudeCode.toolName` | `toolCall.name` (`Write`, `Bash`, ...) | `toolCall.name` (`shell`, `apply_patch`, `permissions`) |
| What is about to be written | as the adapter sends it | `rawInput` (the tool's input) | `toolCall.content`: an ACP `diff` per file; `toolCall.locations`: each file (below) |

**Codex file changes on the Java adapter.** An `apply_patch` request shows what is about to be written, before Codex
writes it:
- an added file: a `diff` with no `oldText`, and the new content as `newText`;
- a deleted file: the file on disk as `oldText`, and an empty `newText`;
- an updated file: the file on disk as `oldText`, and Codex's unified diff applied to it as `newText`.

If the diff doesn't apply to the file on disk, the content is the unified diff as text instead. Paths are absolute.

`rawInput` is Codex's request as plain maps, lists and strings, so a Jackson 2 or Jackson 3 mapper writes it as Codex
sent it. It also carries `changes`: path, `type` (`add`, `delete`, `update`), `diff`, and `movePath` for a move. A
command request carries `command`.

Native ACP CLIs and the official Codex adapter don't have a verified mapping yet, so any set option refuses those
routes.

Without a `permissions` handler, every permission request is cancelled. Nothing is approved on the caller's behalf.

### Codex: whose settings apply

Agent Client owns Codex's settings on the Java adapter route: give `CodexAcpBackend` a `CodexSettings` with the
model, reasoning effort and executable (or set `agent-client.codex.*`, below). Unset, Codex chooses.

With `operatorSettings(false)`, the operator's `~/.codex/config.toml` is kept out of each thread as far as the app
server allows. Checked live on codex-cli 0.166.0 with a ChatGPT sign-in:

| From the operator's configuration | With operator settings kept out |
|---|---|
| model, reasoning effort | the app's, else the account's default (`model/list`) |
| service tier | the model's default tier, when it has one; otherwise the operator's still applies |
| MCP servers | each one disabled by name (`mcp_servers.<name>.enabled = false`). An empty `mcp_servers` table merges rather than replaces, so it is not used |
| servers contributed by plugins and apps | removed (`features.apps` and `features.plugins` off) |
| global `AGENTS.md` (`$CODEX_HOME/AGENTS.md`), exec-policy rules | **still apply**: no per-thread setting turns them off |

The sign-in is not part of the configuration and is unaffected. `project_doc_max_bytes = 0` does not remove the global
`AGENTS.md`, so it is not used either.

## Configuration: one property chooses the CLI

`AcpRouteSettings` reads the same property names in Spring Boot, Quarkus and Micronaut:

| Property | Meaning |
|---|---|
| `agent-client.acp.cli` | `claude`, `codex` or `grok`. Required; without it no settings bean is created (Quarkus: injecting it fails with this message) |
| `agent-client.acp.routes` | routes to try, in order: `java-adapter`, `official-adapter`, `native` (default: all three) |
| `agent-client.acp.extra-instructions` | appended to the agent's system prompt |
| `agent-client.acp.operator-settings` | `false` keeps the operator's CLI settings out |
| `agent-client.acp.ask-before-acting` | `true` asks the client before the agent acts |
| `agent-client.codex.model`, `agent-client.codex.reasoning-effort`, `agent-client.codex.executable-path` | Codex on the Java adapter route |

Inject the settings and add what only the application knows:

```java
@Autowired AcpRouteSettings settings;      // Spring Boot; @Inject in Quarkus and Micronaut

try (var agent = AcpRoutes.connect(settings.request()
        .workingDirectory(workspace)
        .sessionUpdates(notification -> forward(notification.update()))
        .permissions(request -> askAPerson(request))
        .build())) {
    agent.prompt("Summarise claim 42");
}
```

Switching the application from Claude Code to Codex is `agent-client.acp.cli=codex`. Spring Boot creates the bean
through `AcpRouteAutoConfiguration`; Quarkus through `AcpRouteProducer`, registered when this module is on the
classpath; Micronaut through `AcpRouteFactory`. Outside a framework, `AcpRouteSettings.from(name -> ...)` reads any
property source.

## The Java adapter

`AgentClientAcpAgent` serves an `AcpBackend` as an ACP agent. `ClaudeAcpBackend` and `CodexAcpBackend` are included.
Each ACP session is one retained Agent Client session, so the conversation is kept across turns. Each turn streams
its progress as session updates: agent text becomes message chunks, and tool use becomes tool calls. Permission
requests from the provider become `session/request_permission` to the ACP client, and the provider waits for the
answer. Cancelling a turn cancels the execution. `AgentClientAcpAgent.run(backend, new StdioAcpAgentTransport())`
serves the same agent over stdio, for a client that launches the JVM as its agent process.

## Callers, the client's `_meta`, and cancelling

An application can name whom a session is for, and pass its own `session/new` `_meta`:

```java
try (var claude = AcpRoutes.connect(AcpRouteRequest.builder("claude")
        .routes(AcpRoute.JAVA_ADAPTER)
        .caller(new AcpCaller("alice", "Alice"))          // or .identityCapture(...) for the signed-in user
        .sessionMeta(Map.of("claimsDesk", Map.of("claim", "CLM-42")))
        .options(AcpSessionOptions.builder().askBeforeActing(true).build())
        .permissions(request -> askAPerson(request))
        .build())) {
    var stop = new CancellationSignal();                  // stop.cancel() from a Stop button
    claude.prompt("Summarise the claim", new AcpCaller("bob"), stop);
    claude.prompt("And the next step");                   // for the session's caller, alice
}
```

- **The caller** goes in `session/new` `_meta` under `agentclientprotocol.com/java-sdk/caller`, and with each
  `prompt(text)`. A prompt that names its own caller takes precedence for that turn. `identityCapture(...)` makes the
  client derive the caller from the signed-in user instead.
- **The client's `_meta`** is merged with what the route sets for the portable options, on every route. Keys only one
  side sets are kept, nested objects merge key by key, and equal values are kept once. A key both sides set to
  different values, such as `systemPrompt.append` on the Claude Node adapter while `extraInstructions` is set, refuses
  that route with the key named: set it through the portable options instead.
- **On the Java adapter**, each permission request carries the turn's caller (the prompt's, else the session's), and
  the backend reads it, and who answered (the caller in the answer's `_meta`), from `AcpPermissionAsker`.
- **Cancelling**: `stop.cancel()` or `connection.cancel()` sends `session/cancel`. The Java adapter cancels the
  provider's execution (Claude Code's turn, Codex's app-server interrupt), and the turn ends with stop reason
  `cancelled`. The session stays usable.
- **An application that is itself an ACP agent**, such as one that serves people over ACP and runs an agentic CLI
  behind it, builds the request with an `AcpForwarder`'s `syncSessionUpdateHandler()` and
  `syncRequestPermissionHandler()`, and calls `forwarder.forward(context, connection.client(), new
  PromptRequest(connection.sessionId(), request.prompt(), null))` from its prompt handler. The upstream turn's caller
  then reaches the downstream permission requests, those requests go up under the upstream session, the answerer comes
  back down, and an upstream cancel stops the downstream turn. The Java adapter itself is not a forwarder: it bridges
  to Agent Client providers, not to another ACP client.

## Parity

The ten provider parity scenarios run on every route of a CLI. The classes are `ClaudeJavaAdapterParityIT`,
`ClaudeNodeAdapterParityIT`, `CodexJavaAdapterParityIT` and `CodexOfficialAdapterParityIT`. `NormalizedBehaviourIT`
checks the normalized behaviour itself:

- a session that asks before acting doesn't write when the answer is no, and every request names its tool;
- extra instructions apply;
- a workspace `CLAUDE.md` doesn't apply when the operator's settings are kept out, and does apply on the Node route
  when they're let in;
- Codex runs on the Java adapter with the operator's settings kept out.

`AppServerOperatorSettingsIT` in `codex-cli-sdk` checks, against the installed Codex, which of the operator's
settings a thread gets with and without them kept out.

`CallerAndCancelIT` checks, on the Claude and Codex Java adapter routes, that each permission request carries the
session's caller and that cancelling mid-turn ends the turn as `cancelled` with the session still usable.

All of these are live and run on the existing `claude` and `codex` logins. Run the Claude ones through
`~/scripts/claude-run.sh` from inside a Claude Code session. To run them on a schedule against new CLI releases,
dispatch them with the CLI versions of your choice. The scheduling itself is not part of this module.
