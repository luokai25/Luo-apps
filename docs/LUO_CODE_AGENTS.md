# Luo Code Agents — Claude Code Integration

## Product behavior

Luo Code recognizes /claude and /claude <instruction>. The goal is to let a user build a project with Claude Code, review its changes, and publish the result as a sandboxed Luo App Module that appears as its own icon in the Luo Apps launcher.

A slash-command match is not proof of a live agent session. The Android setup flow currently saves connection settings and tests the host health endpoint; session creation, project sync, live event UI and app-module publishing remain follow-up work.

## Current architecture

- Android is the editor/client. It does not embed the Agent SDK, run the Claude CLI, or receive Docker access.
- The self-hosted Linux control plane creates one worker container and one private Docker network per session.
- Each worker runs the unmodified Claude Code CLI through the official TypeScript Agent SDK.
- The worker uses its own temporary 768 MiB workspace, Claude config directory, memory limit, CPU limit and internal token. Session workspaces and transcripts live only for the worker lifetime; host restart removes orphaned labelled workers.
- Worker egress is only through a Squid proxy on an internal Docker network. The proxy allowlists Anthropic API and selected package/source domains.
- Project uploads are explicitly selected by the user through Android SAF and bounded to 400 files, 1.5 MiB per file and 20 MiB total. Path traversal, duplicate paths, symlinks and .git are rejected.
- settingSources=[] and disabled auto-memory prevent project settings and cross-session auto-memory from being loaded. Each session gets a unique Claude config directory.
- Agent starts in plan/read-only mode. Execute mode uses canUseTool permission callbacks; requests default to deny and expire after two minutes. The user can cancel a running turn.
- API key and host token are stored encrypted with Android Keystore. V1 sends a user-owned Anthropic API key to the configured host only when creating a session; the health test sends neither secret.
- The real API key stays in host control-plane memory. A private relay on Docker-only port 8789 injects it into Anthropic API requests. The worker/CLI receives only a random per-session relay token; shell tools do not receive the real key. Direct worker egress to Anthropic domains is blocked.
- The worker passes only an allowlisted environment to the CLI subprocess, redacts common token patterns in displayed output, and does not log request bodies.

## Slash command behavior

- /claude opens the Claude Agent setup/session surface for the active project.
- /claude <instruction> preserves the instruction as the intended first task.
- Unknown slash commands are rejected and never executed as shell input.
- V1 uses an Anthropic API key owned by the user. It does not collect or proxy Claude.ai OAuth/subscription credentials.

## Agent Host implementation

Source: services/claude-agent-host/.

- host.mjs — per-user bearer authentication, session lifecycle, Docker worker orchestration, HTTPS enforcement in production, SSE proxying and owner checks.
- worker.mjs — Agent SDK session, plan/execute modes, permission requests, cancellation, events, file manifest and bounded file preview.
- policy.mjs — upload/path limits and constant-time bearer-token comparison.
- Dockerfile, host.Dockerfile, proxy/ and docker-compose.yml — worker, control-plane and restricted-egress images.
- .env.example — configuration template; copy to .env and replace the sample token. Never commit .env.
- .github/workflows/claude-agent-host.yml — Node policy tests, syntax checks and all three Docker image builds.

The host uses the Docker socket and is root-equivalent on its machine. It must run on a dedicated Linux VM, behind TLS/firewall controls, not beside unrelated workloads. It is not a Render free-tier deployment. Sessions are temporary, limited to four active host-wide and two per owner, and expire after four hours. The default SDK budget is $5 estimated per turn; SDK estimates are not a hard Anthropic billing cap.

Pinned integration spike versions: Node 22, Agent SDK 0.3.346 and unmodified Claude Code CLI 2.1.346. Recheck advisories before release.

## Anthropic terms and authentication

Production host startup is blocked unless LUO_CLAUDE_CODE_COMMERCIAL_TERMS_CONFIRMED=true is set. This flag is only an operational gate; it is not a substitute for obtaining/reviewing any required Anthropic commercial agreement.

V1 supports user-owned Anthropic API keys and direct billing to the key owner. The CLI login command and updates are disabled in this first version. No Claude.ai login token or consumer subscription credential is collected, stored or proxied. The official CLI remains unmodified.

Official references:
- https://code.claude.com/docs/en/agent-sdk/typescript
- https://code.claude.com/docs/en/agent-sdk/hosting
- https://code.claude.com/docs/en/legal-and-compliance

## Luo App Module packaging — next milestone

Generated projects must not be loaded as arbitrary native code into the main Luo Apps process.

- Validate a manifest containing stable ID, display name, version, icon, entry point, minimum runtime version and declared capabilities.
- Initial modules use an isolated web runtime with strict Content Security Policy, no Android JavaScript bridge, no implicit file access and explicit network permissions.
- Modules appear as independent launcher icons and can be disabled, removed or rolled back.
- Native APK export is a separate, user-triggered build/sign/install workflow.
- User reviews generated source and requested permissions before adding a module.

## Remaining work

1. Finish end-to-end Android host/session validation and test the private credential relay with a user-owned API key.
2. Add richer side-by-side diffs and conflict-resolution UI for file changes.
3. Deploy the control plane on a dedicated Linux host only after commercial/legal review and secret provisioning.
4. Implement the Luo App Module manifest, validator, isolated runtime and launcher registry.
5. Add end-to-end integration, isolation, network-egress, credential-redaction and Android device tests.
