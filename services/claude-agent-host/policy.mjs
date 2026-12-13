import path from "node:path";
import { realpath, lstat } from "node:fs/promises";
import { timingSafeEqual } from "node:crypto";

export const MAX_PROMPT_CHARS = 20_000;
export const MAX_BODY_BYTES = 30_000_000;
export const MAX_FILE_BYTES = 1_500_000;
export const MAX_PROJECT_BYTES = 20_000_000;
export const MAX_PROJECT_FILES = 400;

export function safeRelativePath(value) {
  if (typeof value !== "string" || !value || value.length > 512) return null;
  if (value.includes("\\") || value.includes("\0") || value.startsWith("/") || /^[A-Za-z]:/.test(value)) return null;
  const parts = value.split("/");
  if (parts.some((part) => !part || part === "." || part === ".." || part === ".git")) return null;
  return parts.join("/");
}

export function safePrompt(value) {
  return typeof value === "string" && value.trim().length > 0 && value.length <= MAX_PROMPT_CHARS;
}

export function safeProjectFiles(files) {
  if (!Array.isArray(files) || files.length > MAX_PROJECT_FILES) return false;
  let total = 0;
  const seen = new Set();
  for (const file of files) {
    const relative = safeRelativePath(file?.path);
    if (!relative || seen.has(relative) || typeof file.contentBase64 !== "string") return false;
    seen.add(relative);
    if (!/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(file.contentBase64)) return false;
    const bytes = Buffer.from(file.contentBase64, "base64");
    if (bytes.length > MAX_FILE_BYTES) return false;
    total += bytes.length;
    if (total > MAX_PROJECT_BYTES) return false;
  }
  return true;
}

export async function resolveInside(root, relative) {
  const clean = safeRelativePath(relative);
  if (!clean) throw new Error("Unsafe project path");
  const realRoot = await realpath(root);
  const destination = path.resolve(realRoot, clean);
  if (destination !== realRoot && !destination.startsWith(realRoot + path.sep)) throw new Error("Path escapes workspace");
  let current = realRoot;
  for (const part of clean.split("/")) {
    current = path.join(current, part);
    try {
      const info = await lstat(current);
      if (info.isSymbolicLink()) throw new Error("Symbolic links are not allowed");
    } catch (error) {
      if (error.code === "ENOENT") break;
      throw error;
    }
  }
  return destination;
}

export function tokenMatches(provided, expected) {
  if (typeof provided !== "string" || typeof expected !== "string" || !provided || !expected) return false;
  const a = Buffer.from(provided);
  const b = Buffer.from(expected);
  return a.length === b.length && timingSafeEqual(a, b);
}
