import test from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, mkdir, symlink, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { safeRelativePath, safePrompt, safeProjectFiles, resolveInside, tokenMatches, isSensitiveProjectPath } from "../policy.mjs";

test("blocks traversal, absolute paths, backslashes and .git", () => {
  for (const value of ["/etc/passwd", "../secret", "src/../../x", "C:/Windows", "src\\main.kt", ".git/config", ""]) {
    assert.equal(safeRelativePath(value), null);
  }
  assert.equal(safeRelativePath("src/Main.kt"), "src/Main.kt");
  assert.equal(safeRelativePath(".github/workflows/ci.yml"), ".github/workflows/ci.yml");
});

test("excludes secrets and generated dependency folders", () => {
  for (const value of [".env", ".env.production", "secrets.json", "local.properties", "app/release.jks", ".ssh/id_ed25519", "node_modules/pkg/index.js"]) {
    assert.equal(isSensitiveProjectPath(value), true, value);
    assert.equal(safeProjectFiles([{ path: value, contentBase64: "aGVsbG8=" }]), false, value);
  }
  assert.equal(isSensitiveProjectPath("src/Main.kt"), false);
});

test("bounds prompts and project uploads", () => {
  assert.equal(safePrompt("make an app"), true);
  assert.equal(safePrompt(" "), false);
  assert.equal(safePrompt("x".repeat(20_001)), false);
  assert.equal(safeProjectFiles([{ path: "a.txt", contentBase64: "aGVsbG8=" }]), true);
  assert.equal(safeProjectFiles([{ path: "../x", contentBase64: "aGVsbG8=" }]), false);
  assert.equal(safeProjectFiles([{ path: "a", contentBase64: "aGVsbG8=" }, { path: "a", contentBase64: "d29ybGQ=" }]), false);
  assert.equal(safeProjectFiles([{ path: "a", contentBase64: "not base64!" }]), false);
});

test("rejects symlink traversal", async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), "luo-root-"));
  const outside = await mkdtemp(path.join(os.tmpdir(), "luo-outside-"));
  try {
    await mkdir(path.join(root, "src"));
    await symlink(outside, path.join(root, "escape"));
    assert.equal(await resolveInside(root, "src/Main.kt"), path.join(root, "src", "Main.kt"));
    await assert.rejects(resolveInside(root, "escape/secret.txt"), /Symbolic links/);
  } finally {
    await rm(root, { recursive: true, force: true });
    await rm(outside, { recursive: true, force: true });
  }
});

test("compares host tokens", () => {
  assert.equal(tokenMatches("token-123", "token-123"), true);
  assert.equal(tokenMatches("token-123", "token-1234"), false);
  assert.equal(tokenMatches("", "token-123"), false);
});
