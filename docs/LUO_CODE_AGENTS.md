# Luo Code Agents — Claude Code Integration

## Product intent

Luo Code accepts slash commands. The first provider is `/claude`, which starts a Claude Code-powered coding session against the currently selected project. The user can describe a feature in natural language, inspect proposed changes, approve edits, run checks, preview the result, and publish a generated Luo App Module into the Luo Apps launcher.

This is a planned integration contract. A visible command or setup screen is not proof that a live Claude session is connected.

## Runtime architecture

- Android is the client/editor and never embeds the Claude Agent SDK or executes the Claude Code CLI.
- A separate Linux agent host runs the official TypeScript Agent SDK. The SDK starts a Claude Code CLI subprocess per session; it is a long-lived process with a working directory and local session state, not a stateless HTTP call.
- The host is authenticated independently from Anthropic. The user's Anthropic API key is supplied to the host through a secret manager/environment configuration. Luo Apps must not collect Claude.ai OAuth tokens, reuse consumer subscription credentials, or proxy Claude.ai login.
- The Android client connects to the host over HTTPS, authenticates with a revocable Luo agent-host token, and syncs only the project folder the user explicitly selected through Android's Storage Access Framework.
- Every task gets a unique workspace and Claude config directory. Do not share `cwd`, transcript storage, config directories, project settings or auto-memory between users/sessions.
- The host must run each agent in a container/sandbox with CPU, memory, disk, wall-clock and network-egress limits. A shared process with a path prefix is not sufficient isolation.
- Start in plan/read-only mode. File edits and shell/build commands require explicit approval in the Luo Code UI. Never enable `bypassPermissions` for a user session.
- The agent host must cap turns, request size, project archive size, active sessions, event retention and output size. Persist resumable session transcripts only with explicit retention controls.
- The app displays tool activity, changed-file summaries, build/test output, token/cost information when provided, and an interrupt/cancel action.

## Slash command behavior

- `/claude` selects the Claude provider and opens/resumes its session for the active project.
- `/claude <instruction>` starts a task with the supplied instruction.
- Unknown commands remain visible as text and do not execute shell commands.
- The command parser is deterministic and must never interpret arbitrary slash-prefixed text as a system command.

## Host API contract (version 1 proposal)

All routes require `Authorization: Bearer <revocable-host-token>` and HTTPS outside loopback development.

- `GET /health` — protocol version and readiness only; never return secret or environment values.
- `POST /v1/sessions` — create an isolated workspace/session from an explicitly selected project archive and initial prompt; return a random session ID.
- `GET /v1/sessions/{id}/events` — stream progress, assistant text, tool requests, permission requests and final result.
- `POST /v1/sessions/{id}/messages` — send a follow-up prompt.
- `POST /v1/sessions/{id}/permissions/{requestId}` — approve or deny one specific tool request.
- `POST /v1/sessions/{id}/cancel` — interrupt the active agent.
- `GET /v1/sessions/{id}/changes` — return a bounded manifest and diff summary for user review.
- `GET /v1/sessions/{id}/export` — download the resulting project archive after approval.

The server must reject path traversal, absolute paths, symlinks, duplicate archive entries, oversized archives, decompression bombs and unsupported file types. Session IDs must be unguessable and scoped to the authenticated user. Every route must verify session ownership.

## Luo App Module packaging

The first in-launcher target is a sandboxed module, not arbitrary native code loaded into the host app:

- Each module has a validated manifest: stable ID, display name, version, icon asset, entry point, minimum Luo Apps runtime version and declared capabilities.
- Modules appear as independent icons in the Luo launcher and open in a dedicated module host surface.
- The initial runtime is an isolated web module with strict Content Security Policy, no Android JavaScript bridge, no file/content URI access, no implicit network access, and explicit external-link handling.
- Native Android APK export is a separate, user-triggered build/sign/install workflow. It must not be confused with an in-app module or silently installed.
- The user reviews module permissions and generated source before adding it to the launcher. Modules can be disabled, removed and rolled back independently.

## Delivery milestones

1. Stabilize the existing Luo Code editor and make its CI build green.
2. Add the slash-command parser and `/claude` setup/session UI.
3. Implement the authenticated HTTPS host client and a versioned protocol.
4. Build and test the Linux agent host with isolated workspaces, API-key-only Anthropic auth, read-only planning and per-tool approvals.
5. Add safe project-folder sync, diff review, cancellation and session recovery.
6. Implement the Luo App Module manifest, validator, isolated runtime, registry and launcher integration.
7. Add template projects, preview/build pipeline, export and device-level security tests.

## External constraints and references

- The official Claude Agent SDK is Node.js/Linux-host oriented for this architecture and spawns a Claude Code CLI subprocess; it is not an Android/React Native runtime.
- Anthropic's current product rules require API-key authentication for third-party Agent SDK integrations. A third-party app must not offer Claude.ai login or proxy consumer subscription credentials.
- Agent SDK hosting guidance recommends isolated per-session workspaces/config directories and describes a baseline of approximately 1 GiB RAM, 5 GiB disk and 1 CPU per agent as a starting point. Actual limits must be measured and enforced.

Official references:
- https://code.claude.com/docs/en/agent-sdk/typescript
- https://code.claude.com/docs/en/agent-sdk/hosting
- https://code.claude.com/docs/en/legal-and-compliance
