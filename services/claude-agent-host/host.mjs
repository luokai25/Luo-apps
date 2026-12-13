import http from "node:http";
import { randomBytes } from "node:crypto";
import { spawn } from "node:child_process";
import { safeProjectFiles, safePrompt, tokenMatches, MAX_PROJECT_BYTES } from "./policy.mjs";

const PORT = Number(process.env.PORT || 8788);
const RELAY_PORT = Number(process.env.LUO_ANTHROPIC_RELAY_PORT || 8789);
const WORKER_IMAGE = process.env.LUO_AGENT_WORKER_IMAGE || "luo-agent-worker:0.1.0";
const PROXY_CONTAINER = process.env.LUO_AGENT_EGRESS_PROXY_CONTAINER || "luo-agent-egress-proxy";
const HOST_CONTAINER = process.env.LUO_AGENT_HOST_CONTAINER_NAME || process.env.HOSTNAME || "";
const PROXY_URL = "http://egress-proxy:3128";
const BODY_LIMIT = Math.ceil(MAX_PROJECT_BYTES * 4 / 3) + 2_000_000;
const TTL = 4 * 60 * 60 * 1000;
const sessions = new Map();
const budget = Number(process.env.LUO_MAX_TURN_BUDGET_USD || 5);
if (!Number.isFinite(budget) || budget <= 0 || budget > 20) throw new Error("Set LUO_MAX_TURN_BUDGET_USD between 0 and 20.");
if (!HOST_CONTAINER) throw new Error("LUO_AGENT_HOST_CONTAINER_NAME is required.");
if (process.env.NODE_ENV === "production" && process.env.LUO_CLAUDE_CODE_COMMERCIAL_TERMS_CONFIRMED !== "true") {
  throw new Error("Production Claude Code hosting requires reviewed Anthropic commercial terms.");
}
let rawTokens;
try { rawTokens = JSON.parse(process.env.LUO_AGENT_HOST_TOKENS || "{}"); }
catch { throw new Error("LUO_AGENT_HOST_TOKENS must be a JSON object."); }
const tokens = Object.entries(rawTokens);
if (!tokens.length || tokens.some(([owner, token]) => !owner || typeof token !== "string" || token.length < 32)) {
  throw new Error("Configure per-user host tokens (at least 32 characters each).");
}

function send(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, { "content-type": "application/json; charset=utf-8", "content-length": Buffer.byteLength(body), "cache-control": "no-store", "x-content-type-options": "nosniff" });
  res.end(body);
}
async function readJson(req) {
  let size = 0; const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > BODY_LIMIT) throw Object.assign(new Error("Request too large"), { status: 413 });
    chunks.push(chunk);
  }
  if (!size) return {};
  try { return JSON.parse(Buffer.concat(chunks).toString("utf8")); }
  catch { throw Object.assign(new Error("Invalid JSON"), { status: 400 }); }
}
function ownerOf(req) {
  const auth = req.headers.authorization || "";
  if (!auth.startsWith("Bearer ")) return null;
  const value = auth.slice(7);
  for (const [owner, token] of tokens) if (tokenMatches(value, token)) return owner;
  return null;
}
function docker(args, timeout = 30_000) {
  return new Promise((resolve, reject) => {
    const child = spawn("docker", args, { stdio: ["ignore", "pipe", "pipe"] });
    let out = "", err = "";
    const timer = setTimeout(() => child.kill("SIGKILL"), timeout);
    child.stdout.on("data", (chunk) => { out += chunk.toString(); if (out.length > 64000) child.kill("SIGKILL"); });
    child.stderr.on("data", (chunk) => { err += chunk.toString(); if (err.length > 64000) child.kill("SIGKILL"); });
    child.on("error", (error) => { clearTimeout(timer); reject(error); });
    child.on("close", (code) => {
      clearTimeout(timer);
      if (code === 0) resolve(out.trim());
      else reject(new Error("Docker operation failed (" + code + "): " + err.slice(0, 1000)));
    });
  });
}
async function callWorker(session, route, options = {}) {
  const { timeoutMs = 30000, ...fetchOptions } = options;
  const response = await fetch(session.url + route, {
    ...fetchOptions,
    headers: { authorization: "Bearer " + session.internalToken, ...(fetchOptions.headers || {}) },
    ...(fetchOptions.signal ? {} : { signal: timeoutMs > 0 ? AbortSignal.timeout(timeoutMs) : undefined })
  });
  return response;
}
async function cleanupOrphans() {
  const containers = await docker(["ps", "-aq", "--filter", "label=com.luo.agent.managed=true"]);
  for (const id of containers.split(/\s+/).filter(Boolean)) await docker(["rm", "-f", id]).catch(() => {});
  const networks = await docker(["network", "ls", "-q", "--filter", "label=com.luo.agent.managed=true"]);
  for (const id of networks.split(/\s+/).filter(Boolean)) {
    await docker(["network", "disconnect", PROXY_CONTAINER, id]).catch(() => {});
    await docker(["network", "disconnect", HOST_CONTAINER, id]).catch(() => {});
    await docker(["network", "rm", id]).catch(() => {});
  }
}
async function cleanup(session) {
  if (session.cleaning) return;
  session.cleaning = true;
  await docker(["rm", "-f", session.container]).catch(() => {});
  await docker(["network", "disconnect", PROXY_CONTAINER, session.network]).catch(() => {});
  await docker(["network", "disconnect", HOST_CONTAINER, session.network]).catch(() => {});
  await docker(["network", "rm", session.network]).catch(() => {});
  session.apiKey = "";
  sessions.delete(session.id);
}
async function createSession(owner, body) {
  if (typeof body.apiKey !== "string" || body.apiKey.trim() !== body.apiKey || /\s/.test(body.apiKey) || body.apiKey.length < 16 || body.apiKey.length > 512) {
    throw Object.assign(new Error("A user-owned Anthropic API key is required for this first version."), { status: 400 });
  }
  if (!safeProjectFiles(body.files || [])) throw Object.assign(new Error("Project files failed validation."), { status: 400 });
  if (sessions.size >= 4 || [...sessions.values()].filter((s) => s.owner === owner).length >= 2) throw Object.assign(new Error("Agent host is at capacity."), { status: 429 });
  const id = randomBytes(18).toString("base64url");
  const suffix = randomBytes(12).toString("hex");
  const network = "luo-agent-" + suffix;
  const container = "luo-agent-worker-" + suffix;
  const alias = "agent-" + suffix;
  const internalToken = randomBytes(32).toString("base64url");
  const session = { id, owner, network, container, internalToken, apiKey: body.apiKey, url: "http://" + alias + ":8787", createdAt: Date.now() };
  try {
    await docker(["network", "create", "--internal", "--label", "com.luo.agent.managed=true", network]);
    await docker(["network", "connect", "--alias", "egress-proxy", network, PROXY_CONTAINER]);
    await docker(["network", "connect", "--alias", "luo-agent-host", network, HOST_CONTAINER]);
    await docker([
      "run", "-d", "--name", container, "--label", "com.luo.agent.managed=true",
      "--network", network, "--network-alias", alias,
      "--memory", "2g", "--cpus", "1", "--pids-limit", "256",
      "--read-only", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
      "--user", "10001:10001",
      "--tmpfs", "/workspace:rw,nosuid,nodev,size=768m,uid=10001,gid=10001",
      "--tmpfs", "/tmp:rw,noexec,nosuid,size=512m,uid=10001,gid=10001",
      "--tmpfs", "/home/luo-agent:rw,noexec,nosuid,size=32m,uid=10001,gid=10001",
      "--env", "LUO_INTERNAL_TOKEN=" + internalToken,
      "--env", "LUO_SESSION_ID=" + id,
      "--env", "LUO_WORKSPACE=/workspace",
      "--env", "CLAUDE_CONFIG_DIR=/tmp/claude-config",
      "--env", "HTTPS_PROXY=" + PROXY_URL,
      "--env", "HTTP_PROXY=" + PROXY_URL,
      "--env", "NO_PROXY=localhost,127.0.0.1",
      "--env", "LUO_MAX_TURN_BUDGET_USD=" + budget,
      WORKER_IMAGE
    ]);
    let ready = false;
    for (let i = 0; i < 30; i++) {
      try { if ((await callWorker(session, "/health")).ok) { ready = true; break; } } catch {}
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    if (!ready) throw new Error("Agent worker startup timed out.");
    const configured = await callWorker(session, "/internal/config", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ files: body.files || [] })
    });
    if (!configured.ok) throw new Error("Worker rejected session configuration.");
    sessions.set(id, session);
    if (body.prompt) {
      const accepted = await callWorker(session, "/internal/message", {
        method: "POST", headers: { "content-type": "application/json" },
        body: JSON.stringify({ prompt: body.prompt, mode: "plan" })
      });
      if (!accepted.ok) { await cleanup(session); throw new Error("Initial plan was not accepted."); }
    }
    return { id, status: "ready", protocol: "luo-agent-host/1", expiresInSeconds: TTL / 1000 };
  } catch (error) {
    await cleanup(session);
    throw error;
  }
}
async function proxy(req, res, session, route, method = req.method) {
  const body = method === "GET" || method === "DELETE" ? undefined : await readJson(req);
  const controller = new AbortController();
  res.on("close", () => controller.abort());
  const upstream = await callWorker(session, route, {
    method, timeoutMs: route.startsWith("/internal/events") ? 0 : 30000, signal: controller.signal,
    ...(body === undefined ? {} : { headers: { "content-type": "application/json" }, body: JSON.stringify(body) })
  });
  res.writeHead(upstream.status, { "content-type": upstream.headers.get("content-type") || "application/json", "cache-control": "no-store", "x-content-type-options": "nosniff" });
  if (!upstream.body) return res.end();
  for await (const chunk of upstream.body) res.write(chunk);
  res.end();
}

await cleanupOrphans();

async function readBuffer(req, limit = 25_000_000) {
  let size = 0; const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw Object.assign(new Error("Anthropic request too large"), { status: 413 });
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

const relayServer = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, "http://relay.local");
    const match = url.pathname.match(/^\/_anthropic\/([A-Za-z0-9_-]+)(\/v1\/(?:messages(?:\/count_tokens)?|models))$/);
    if (!match || !["POST", "GET"].includes(req.method)) return send(res, 404, { error: "not_found" });
    const session = sessions.get(match[1]);
    if (!session || !session.apiKey) return send(res, 404, { error: "session_not_found" });
    const supplied = req.headers["x-api-key"] || (req.headers.authorization || "").replace(/^Bearer\s+/i, "");
    if (!tokenMatches(supplied, session.internalToken)) return send(res, 401, { error: "unauthorized" });

    const body = req.method === "POST" ? await readBuffer(req) : undefined;
    const headers = new Headers({
      "x-api-key": session.apiKey,
      "anthropic-version": String(req.headers["anthropic-version"] || "2023-06-01"),
      "accept": String(req.headers.accept || "*/*")
    });
    for (const name of ["anthropic-beta", "content-type", "user-agent"]) {
      if (req.headers[name]) headers.set(name, String(req.headers[name]));
    }
    const controller = new AbortController();
    res.on("close", () => controller.abort());
    const upstream = await fetch("https://api.anthropic.com" + match[2] + url.search, {
      method: req.method,
      headers,
      body,
      redirect: "error",
      signal: controller.signal
    });
    const forwarded = {};
    for (const name of [
      "content-type", "request-id", "retry-after", "anthropic-organization-id",
      "anthropic-ratelimit-requests-limit", "anthropic-ratelimit-requests-remaining",
      "anthropic-ratelimit-requests-reset", "anthropic-ratelimit-tokens-limit",
      "anthropic-ratelimit-tokens-remaining", "anthropic-ratelimit-tokens-reset"
    ]) {
      const value = upstream.headers.get(name);
      if (value) forwarded[name] = value;
    }
    forwarded["cache-control"] = "no-store";
    forwarded["x-content-type-options"] = "nosniff";
    res.writeHead(upstream.status, forwarded);
    if (!upstream.body) return res.end();
    for await (const chunk of upstream.body) res.write(chunk);
    res.end();
  } catch (error) {
    if (!res.destroyed) send(res, error.status || 502, { error: error.status ? error.message : "anthropic_relay_failed" });
  }
});

const server = http.createServer(async (req, res) => {
  if (req.url === "/health" && req.method === "GET") return send(res, 200, { ok: true, protocol: "luo-agent-host/1" });
  if (process.env.NODE_ENV === "production" && req.headers["x-forwarded-proto"] !== "https") return send(res, 426, { error: "https_required" });
  const owner = ownerOf(req);
  if (!owner) return send(res, 401, { error: "unauthorized" });
  try {
    const url = new URL(req.url, "http://host.local");
    if (url.pathname === "/v1/sessions" && req.method === "POST") {
      const body = await readJson(req);
      if (!body || typeof body !== "object" || Array.isArray(body)) return send(res, 400, { error: "invalid_request" });
      if (body.prompt !== undefined && !safePrompt(body.prompt)) return send(res, 400, { error: "invalid_prompt" });
      return send(res, 201, await createSession(owner, body));
    }
    const match = url.pathname.match(/^\/v1\/sessions\/([A-Za-z0-9_-]+)(?:\/(.*))?$/);
    if (!match) return send(res, 404, { error: "not_found" });
    const session = sessions.get(match[1]);
    if (!session || session.owner !== owner) return send(res, 404, { error: "session_not_found" });
    if (Date.now() - session.createdAt > TTL) { await cleanup(session); return send(res, 410, { error: "session_expired" }); }
    const sub = match[2] || "";
    if (!sub && req.method === "DELETE") { await cleanup(session); return send(res, 200, { deleted: true }); }
    if (sub === "events" && req.method === "GET") return await proxy(req, res, session, "/internal/events?after=" + encodeURIComponent(url.searchParams.get("after") || "0"));
    if (sub === "messages" && req.method === "POST") return await proxy(req, res, session, "/internal/message", "POST");
    if (sub === "cancel" && req.method === "POST") return await proxy(req, res, session, "/internal/cancel", "POST");
    if (sub === "status" && req.method === "GET") return await proxy(req, res, session, "/internal/status");
    if (sub === "changes" && req.method === "GET") return await proxy(req, res, session, "/internal/changes");
    if (sub === "file" && req.method === "GET") return await proxy(req, res, session, "/internal/file?path=" + encodeURIComponent(url.searchParams.get("path") || ""));
    const permission = sub.match(/^permissions\/([A-Za-z0-9_-]+)$/);
    if (permission && req.method === "POST") return await proxy(req, res, session, "/internal/permissions/" + permission[1], "POST");
    return send(res, 404, { error: "not_found" });
  } catch (error) {
    if (res.destroyed) return;
    return send(res, error.status || 500, { error: error.status ? error.message : "request_failed" });
  }
});
server.listen(PORT, "0.0.0.0", () => console.log("Luo Agent Host ready on port " + PORT));
relayServer.listen(RELAY_PORT, "0.0.0.0", () => console.log("Private Anthropic relay ready on port " + RELAY_PORT));
const expiry = setInterval(() => {
  for (const session of sessions.values()) if (Date.now() - session.createdAt > TTL) void cleanup(session);
}, 60_000);
async function shutdown() {
  clearInterval(expiry);
  server.close();
  relayServer.close();
  await Promise.all([...sessions.values()].map(cleanup));
  process.exit(0);
}
process.on("SIGTERM", shutdown);
process.on("SIGINT", shutdown);
