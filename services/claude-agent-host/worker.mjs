import http from "node:http";
import path from "node:path";
import { createHash } from "node:crypto";
import { mkdir, writeFile, readFile, readdir, lstat } from "node:fs/promises";
import { query } from "@anthropic-ai/claude-agent-sdk";
import { safePrompt, safeRelativePath, safeProjectFiles, isSensitiveProjectPath, resolveInside, tokenMatches, MAX_BODY_BYTES, MAX_FILE_BYTES } from "./policy.mjs";

const PORT = Number(process.env.PORT || 8787);
const ROOT = path.resolve(process.env.LUO_WORKSPACE || "/workspace");
const TOKEN = process.env.LUO_INTERNAL_TOKEN || "";
const CONFIG_DIR = "/tmp/claude-config";
const PROXY = process.env.HTTPS_PROXY || "";
const MAX_OUTPUT_FILE_BYTES = 5_000_000;
if (TOKEN.length < 32) throw new Error("LUO_INTERNAL_TOKEN must be at least 32 characters");
await mkdir(ROOT, { recursive: true });
await mkdir(CONFIG_DIR, { recursive: true });

let configured = false, running = false, abortController = null, turn = 0, eventId = 1;
const events = [], pending = new Map(), clients = new Set();
let baseline = new Map();

function publish(type, data) {
  const item = { id: eventId++, type, data, at: new Date().toISOString() };
  events.push(item);
  if (events.length > 500) events.shift();
  for (const client of clients) if (!client.destroyed) writeEvent(client, item);
}
function writeEvent(res, item) {
  res.write("id: " + item.id + "\nevent: " + item.type + "\ndata: " + JSON.stringify(item.data) + "\n\n");
}
function cleanText(value) {
  return String(value)
    .replace(/(?:sk-ant-|sk-|ghp_|github_pat_|xox[baprs]-)[A-Za-z0-9_-]{12,}/g, "[redacted]")
    .replace(/Bearer\s+[A-Za-z0-9._-]{16,}/gi, "Bearer [redacted]")
    .replace(/((?:api[_-]?key|secret|password|token)\s*[:=]\s*['"]?)[^'"\s,}]+/gi, "$1[redacted]");
}
function redact(value, depth = 0) {
  if (depth > 5) return "[truncated]";
  if (Array.isArray(value)) return value.slice(0, 40).map((v) => redact(v, depth + 1));
  if (!value || typeof value !== "object") return typeof value === "string" ? cleanText(value.slice(0, 2000)) : value;
  const out = {};
  for (const [key, val] of Object.entries(value).slice(0, 60)) {
    out[key] = /api.?key|token|password|secret|authorization|credential/i.test(key) ? "[redacted]" : redact(val, depth + 1);
  }
  return out;
}
function send(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, { "content-type": "application/json; charset=utf-8", "content-length": Buffer.byteLength(body), "cache-control": "no-store", "x-content-type-options": "nosniff" });
  res.end(body);
}
async function json(req) {
  let size = 0; const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw Object.assign(new Error("Body too large"), { status: 413 });
    chunks.push(chunk);
  }
  if (!size) return {};
  try { return JSON.parse(Buffer.concat(chunks).toString("utf8")); }
  catch { throw Object.assign(new Error("Invalid JSON"), { status: 400 }); }
}
function authorized(req) {
  const header = req.headers.authorization || "";
  return header.startsWith("Bearer ") && tokenMatches(header.slice(7), TOKEN);
}
async function manifest() {
  const found = new Map();
  async function walk(dir, rel = "") {
    for (const entry of await readdir(dir, { withFileTypes: true })) {
      if (isSensitiveProjectPath(rel ? rel + "/" + entry.name : entry.name)) continue;
      const name = rel ? rel + "/" + entry.name : entry.name;
      const full = path.join(dir, entry.name), info = await lstat(full);
      if (info.isSymbolicLink()) continue;
      if (info.isDirectory()) await walk(full, name);
      else if (info.isFile() && found.size < 2000) {
        const bytes = await readFile(full);
        found.set(name, { hash: createHash("sha256").update(bytes).digest("hex"), size: info.size, modifiedAt: info.mtime.toISOString() });
      }
    }
  }
  await walk(ROOT);
  return found;
}
async function changes() {
  const current = await manifest(), out = [];
  for (const [name, item] of current) {
    const old = baseline.get(name);
    if (!old) out.push({ path: name, status: "added", size: item.size, modifiedAt: item.modifiedAt, currentHash: item.hash });
    else if (old.hash !== item.hash) out.push({ path: name, status: "modified", size: item.size, modifiedAt: item.modifiedAt, baseHash: old.hash, currentHash: item.hash });
  }
  for (const [name, old] of baseline) if (!current.has(name)) out.push({ path: name, status: "deleted", size: 0, baseHash: old.hash });
  return out.slice(0, 2000);
}
async function askTool(toolName, input, options) {
  const id = options.requestId;
  if (options.signal?.aborted || !id || pending.has(id)) return { behavior: "deny", message: "Permission request cancelled or invalid.", interrupt: true, toolUseID: options.toolUseID };
  publish("permission_request", { requestId: id, toolName, input: redact(input), defaultToNo: true });
  return await new Promise((resolve) => {
    const finish = (allow, reason) => {
      const p = pending.get(id);
      if (!p) return;
      clearTimeout(p.timer);
      pending.delete(id);
      options.signal?.removeEventListener("abort", p.abort);
      resolve(allow
        ? { behavior: "allow", toolUseID: options.toolUseID }
        : { behavior: "deny", message: reason || "User denied this action.", interrupt: false, toolUseID: options.toolUseID });
    };
    const timer = setTimeout(() => finish(false, "Approval timed out; action denied."), 120_000);
    const abort = () => finish(false, "Session cancelled; action denied.");
    pending.set(id, { finish, timer, abort });
    options.signal?.addEventListener("abort", abort, { once: true });
  });
}
async function run(prompt, mode) {
  if (running) throw Object.assign(new Error("Agent is busy"), { status: 409 });
  if (!configured) throw Object.assign(new Error("Session is not configured"), { status: 409 });
  if (!safePrompt(prompt) || !["plan", "execute"].includes(mode)) throw Object.assign(new Error("Invalid prompt or mode"), { status: 400 });
  running = true; turn += 1;
  publish("turn_started", { turn, mode });
  const env = {
    PATH: process.env.PATH || "/usr/local/bin:/usr/bin:/bin",
    HOME: "/home/luo-agent", LANG: "C.UTF-8", TMPDIR: "/tmp", NO_PROXY: "localhost,127.0.0.1,luo-agent-host",
    ANTHROPIC_API_KEY: INTERNAL_TOKEN,
    ANTHROPIC_BASE_URL: "http://luo-agent-host:8789/_anthropic/" + process.env.LUO_SESSION_ID,
    CLAUDE_CONFIG_DIR: CONFIG_DIR,
    CLAUDE_CODE_DISABLE_AUTO_MEMORY: "1", DISABLE_UPDATES: "1",
    DISABLE_LOGIN_COMMAND: "1", CLAUDE_AGENT_SDK_CLIENT_APP: "Luo Apps"
  };
  if (PROXY) { env.HTTPS_PROXY = PROXY; env.HTTP_PROXY = PROXY; }
  try {
    abortController = new AbortController();
    const stream = query({
      prompt,
      options: {
        cwd: ROOT, env, pathToClaudeCodeExecutable: "/usr/local/bin/claude",
        abortController, settingSources: [], permissionMode: mode === "plan" ? "plan" : "default",
        maxTurns: 20, maxBudgetUsd: Number(process.env.LUO_MAX_TURN_BUDGET_USD || 5),
        continue: turn > 1, enableFileCheckpointing: true,
        includePartialMessages: true, canUseTool: askTool
      }
    });
    for await (const message of stream) {
      if (message.type === "assistant") {
        for (const block of (message.message?.content || [])) {
          if (block.type === "text" && block.text) publish("assistant_text", { text: cleanText(block.text).slice(0, 12000) });
          else if (block.type === "tool_use") publish("tool_started", { name: block.name, input: redact(block.input) });
        }
      } else if (message.type === "result") {
        publish("turn_result", { subtype: message.subtype, result: typeof message.result === "string" ? cleanText(message.result).slice(0, 12000) : null, totalCostUsd: message.total_cost_usd ?? null, usage: redact(message.usage || {}) });
      } else if (message.type === "system" && message.subtype === "init") {
        publish("session_ready", { model: message.model, claudeCodeVersion: message.claude_code_version });
      }
    }
    publish("turn_finished", { turn });
  } catch (error) {
    publish("turn_error", { message: cleanText(error?.message || "Agent error").slice(0, 1000) });
  } finally {
    abortController = null; running = false;
  }
}

const server = http.createServer(async (req, res) => {
  if (req.url === "/health" && req.method === "GET") return send(res, 200, { ok: true, protocol: "luo-agent-worker/1", ready: configured });
  if (!authorized(req)) return send(res, 401, { error: "unauthorized" });
  try {
    const url = new URL(req.url, "http://worker.local");
    if (url.pathname === "/internal/config" && req.method === "POST") {
      if (configured) return send(res, 409, { error: "already_configured" });
      const body = await json(req);
      if (!safeProjectFiles(body.files || [])) return send(res, 400, { error: "invalid_config" });
      for (const file of body.files || []) {
        const target = await resolveInside(ROOT, file.path);
        await mkdir(path.dirname(target), { recursive: true });
        await writeFile(target, Buffer.from(file.contentBase64, "base64"), { flag: "wx", mode: 0o644 });
      }
      baseline = await manifest();
      configured = true;
      return send(res, 200, { configured: true, filesSynced: (body.files || []).length });
    }
    if (url.pathname === "/internal/message" && req.method === "POST") {
      const body = await json(req);
      if (!safePrompt(body.prompt) || !["plan", "execute"].includes(body.mode || "plan")) return send(res, 400, { error: "invalid_prompt_or_mode" });
      if (running) return send(res, 409, { error: "turn_in_progress" });
      send(res, 202, { accepted: true });
      void run(body.prompt, body.mode || "plan");
      return;
    }
    if (url.pathname === "/internal/events" && req.method === "GET") {
      const after = Number(url.searchParams.get("after") || req.headers["last-event-id"] || 0);
      res.writeHead(200, { "content-type": "text/event-stream", "cache-control": "no-cache, no-transform", connection: "keep-alive", "x-accel-buffering": "no" });
      for (const item of events) if (item.id > after) writeEvent(res, item);
      clients.add(res);
      const heartbeat = setInterval(() => res.write(": keep-alive\n\n"), 15000);
      res.on("close", () => { clearInterval(heartbeat); clients.delete(res); });
      return;
    }
    const permission = url.pathname.match(/^\/internal\/permissions\/([A-Za-z0-9_-]+)$/);
    if (permission && req.method === "POST") {
      const p = pending.get(permission[1]);
      if (!p) return send(res, 404, { error: "permission_not_found" });
      const body = await json(req);
      if (typeof body.allow !== "boolean") return send(res, 400, { error: "allow_must_be_boolean" });
      p.finish(body.allow, typeof body.reason === "string" ? body.reason.slice(0, 300) : undefined);
      return send(res, 200, { resolved: true });
    }
    if (url.pathname === "/internal/cancel" && req.method === "POST") {
      if (!abortController) return send(res, 409, { error: "no_active_turn" });
      abortController.abort();
      return send(res, 200, { interrupted: true });
    }
    if (url.pathname === "/internal/status" && req.method === "GET") return send(res, 200, { running, turn, pendingPermissions: pending.size, eventCount: events.length });
    if (url.pathname === "/internal/changes" && req.method === "GET") return send(res, 200, { changes: await changes() });
    if (url.pathname === "/internal/file" && req.method === "GET") {
      const relative = url.searchParams.get("path");
      const target = await resolveInside(ROOT, relative);
      const info = await lstat(target);
      if (!info.isFile() || info.size > MAX_OUTPUT_FILE_BYTES) return send(res, 413, { error: "file_too_large_or_unavailable" });
      const bytes = await readFile(target);
      return send(res, 200, { path: relative, contentBase64: bytes.toString("base64"), size: bytes.length });
    }
    return send(res, 404, { error: "not_found" });
  } catch (error) {
    return send(res, error.status || 500, { error: error.status ? error.message : "internal_error" });
  }
});
server.listen(PORT, "0.0.0.0");
process.on("SIGTERM", () => {
  abortController?.abort();
  for (const p of pending.values()) p.finish(false, "Worker shutting down.");
  server.close(() => process.exit(0));
});
