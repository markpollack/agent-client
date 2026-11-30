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
| Keep the operator's settings out | `_meta.claudeCode.options.settingSources: []` (`true` gives `["user","project","local"]`) | `--setting-sources ""` (`true` gives `user,project,local`) | always loaded by the app server; `false` is refused |
| Ask before acting | `session/set_mode` `default` (`false` gives `bypassPermissions`) | auto-approve off, plus a pre-tool-use hook bridged to `session/request_permission` | auto-approve off; Codex approvals bridged to `session/request_permission` |
| Permission requests name their tool | `toolCall.name`, or else `_meta.claudeCode.toolName` | `toolCall.name` (`Write`, `Bash`, ...) | `toolCall.name` (`shell`, `apply_patch`, `permissions`) |

Native ACP CLIs and the official Codex adapter don't have a verified mapping yet, so any set option refuses those
routes.

Without a `permissions` handler, every permission request is cancelled. Nothing is approved on the caller's behalf.

## The Java adapter

`AgentClientAcpAgent` serves an `AcpBackend` as an ACP agent. `ClaudeAcpBackend` and `CodexAcpBackend` are included.
Each ACP session is one retained Agent Client session, so the conversation is kept across turns. Each turn streams
its progress as session updates: agent text becomes message chunks, and tool use becomes tool calls. Permission
requests from the provider become `session/request_permission` to the ACP client, and the provider waits for the
answer. Cancelling a turn cancels the execution. `AgentClientAcpAgent.run(backend, new StdioAcpAgentTransport())`
serves the same agent over stdio, for a client that launches the JVM as its agent process.

## Parity

The ten provider parity scenarios run on every route of a CLI. The classes are `ClaudeJavaAdapterParityIT`,
`ClaudeNodeAdapterParityIT`, `CodexJavaAdapterParityIT` and `CodexOfficialAdapterParityIT`. `NormalizedBehaviourIT`
checks the normalized behaviour itself:

- a session that asks before acting doesn't write when the answer is no, and every request names its tool;
- extra instructions apply;
- a workspace `CLAUDE.md` doesn't apply when the operator's settings are kept out, and does apply on the Node route
  when they're let in.

All of these are live and run on the existing `claude` and `codex` logins. Run the Claude ones through
`~/scripts/claude-run.sh` from inside a Claude Code session. To run them on a schedule against new CLI releases,
dispatch them with the CLI versions of your choice. The scheduling itself is not part of this module.
