# Luo Claude Agent Host

A self-hosted Linux/Docker service that runs one unmodified Claude Code CLI process per Luo Code session. Android is only the client; it never receives Docker access or runs Claude Code locally.

## Implemented

- Per-user host bearer tokens configured through an uncommitted \`.env\` file.
- One private Docker network and one worker container per session.
- 2 GiB RAM, 1 CPU, 256 process limit, non-root UID, read-only container root, dropped Linux capabilities, no-new-privileges, and bounded tmpfs workspace.
- Worker network is internal. Squid is its only outbound route and applies a domain allowlist.
- Project upload is limited to 400 files, 1.5 MiB per file and 20 MiB total. Absolute paths, traversal, duplicate paths, and \`.git\` are rejected.
- The real API key remains only in the host control-plane process memory. A private, unexposed relay on port 8789 injects it into requests to api.anthropic.com. The worker receives only a random per-session relay token; the CLI and shell tools never receive the real key.
- Worker networks cannot connect directly to Anthropic: the egress proxy allowlist deliberately excludes Anthropic domains. The worker reaches the private relay through a Docker-only network alias; port 8789 is not published to the host or internet.
- Plan mode is the default. Execute mode uses tool permission callbacks; approvals expire after two minutes and default to deny.
- SSE event stream, cancellation, status, changed-file manifest, bounded file preview, four-hour expiry and orphan-container cleanup.
- SDK and CLI versions are pinned to Agent SDK 0.3.346 and Claude Code CLI 2.1.346.

## Build and run

This reference host requires a dedicated Linux machine with Docker Engine and Docker Compose. It is not a Render free-tier service: the control plane uses the Docker socket to create isolated per-session containers.

1. Copy \`.env.example\` to \`.env\`.
2. Replace the example owner token with a cryptographically random token of at least 32 characters. Configure one token per Luo account.
3. Review Anthropic's current Claude Code commercial terms. Do not enable production mode until the required agreement is in place.
4. Build the worker image: \`docker compose --profile build build worker-image\`.
5. Start the control plane and egress proxy: \`docker compose up -d --build host egress-proxy\`.
6. Put a TLS reverse proxy in front of \`127.0.0.1:8788\`. Production mode requires the trusted proxy to set \`X-Forwarded-Proto: https\`. Do not expose the host port directly.

The control plane mounts \`/var/run/docker.sock\`, making it root-equivalent on its host. Use a dedicated VM, keep the API behind TLS and firewall rules, and do not co-host unrelated workloads. Do not log request bodies at the TLS proxy because session creation contains the user's API key.

## API v1

All routes except \`GET /health\` require \`Authorization: Bearer <per-user-host-token>\`.

- \`POST /v1/sessions\`: \`{ "apiKey": "...", "files": [{"path":"src/Main.kt","contentBase64":"..."}], "prompt":"optional first task" }\`. The initial task always starts in plan mode.
- \`GET /v1/sessions/{id}/events?after=0\`: Server-Sent Events.
- \`POST /v1/sessions/{id}/messages\`: \`{ "prompt":"...", "mode":"plan" }\`; use \`execute\` only after the user reviews the plan.
- \`POST /v1/sessions/{id}/permissions/{requestId}\`: \`{ "allow": true }\` or \`{ "allow": false }\`.
- \`POST /v1/sessions/{id}/cancel\`: interrupt the active turn.
- \`GET /v1/sessions/{id}/status\`, \`GET /changes\`, \`GET /file?path=...\`.
- \`DELETE /v1/sessions/{id}\`: destroy the worker and its temporary project.

The host defaults to a $5 estimated SDK budget per turn, configurable with \`LUO_MAX_TURN_BUDGET_USD\` (maximum 20). This SDK budget is not a hard Anthropic billing cap. Sessions are temporary and do not survive a host restart.

## Legal and authentication boundary

V1 accepts a user-owned Anthropic API key and bills the key owner directly. Luo Apps does not collect, store or proxy Claude.ai OAuth/subscription credentials. The official Claude Code CLI remains unmodified; auto-updates and its login command are disabled in the worker for this API-key-only first version.

Anthropic's current legal documentation says commercial terms are required when Claude Code is preinstalled or run as part of a product or hosted sandbox. Production startup is blocked unless \`LUO_CLAUDE_CODE_COMMERCIAL_TERMS_CONFIRMED=true\` is set after the terms have actually been reviewed and satisfied. This flag is not a substitute for obtaining the agreement.

The Agent SDK is not an OS sandbox. Docker isolation, outbound network filtering, resource limits, per-session config/workspaces, and explicit user approvals are all required.