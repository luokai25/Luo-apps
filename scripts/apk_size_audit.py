#!/usr/bin/env python3
"""Audit universal Luo Apps APKs without third-party dependencies.

The report records exact APK bytes, SHA-256, bundled ABI contents, compressed and
uncompressed payload totals, DEX/native-library counts and largest ZIP entries.
The published universal APK must contain every supported ABI and no unknown ABI.
"""
from __future__ import annotations

import argparse
import hashlib
import re
import zipfile
from collections import Counter
from pathlib import Path
from typing import Any

SUPPORTED_ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
SIZE_WARNING_BYTES = 60 * 1024 * 1024


def human_bytes(value: int) -> str:
    amount = float(value)
    for unit in ("B", "KiB", "MiB", "GiB"):
        if amount < 1024 or unit == "GiB":
            return f"{amount:.2f} {unit}" if unit != "B" else f"{value:,} B"
        amount /= 1024
    return f"{value:,} B"


def classify_entry(name: str) -> str:
    if re.fullmatch(r"classes\d*\.dex", name):
        return "DEX"
    if name == "resources.arsc":
        return "Resource table"
    if name.startswith("lib/"):
        return "Native libraries"
    if name.startswith("assets/"):
        return "Assets"
    if name.startswith("res/"):
        return "Resources"
    if name.startswith("META-INF/"):
        return "Metadata"
    return "Other"


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def audit_apk(path: Path) -> dict[str, Any]:
    is_universal = path.name.endswith("-universal.apk")
    expected_abi = "universal" if is_universal else next((abi for abi in SUPPORTED_ABIS if path.name.endswith(f"-{abi}.apk")), None)
    if expected_abi is None:
        raise ValueError(f"{path.name}: filename must end with -universal.apk or a supported ABI suffix")
    try:
        with zipfile.ZipFile(path, "r") as archive:
            entries = [entry for entry in archive.infolist() if not entry.is_dir()]
            if not entries:
                raise ValueError(f"{path.name}: APK contains no files")
            duplicates = sorted(name for name, count in Counter(entry.filename for entry in entries).items() if count > 1)
            if duplicates:
                raise ValueError(f"{path.name}: duplicate ZIP paths: {chr(44).join(duplicates[:5])}")
            actual_abis = sorted({
                parts[1]
                for entry in entries
                if len(parts := entry.filename.split("/")) >= 3 and parts[0] == "lib"
            })
            if is_universal:
                if actual_abis != sorted(SUPPORTED_ABIS):
                    raise ValueError(f"{path.name}: universal APK must contain exactly {sorted(SUPPORTED_ABIS)}, found {actual_abis or 'no native ABI'}")
            elif actual_abis != [expected_abi]:
                raise ValueError(f"{path.name}: expected only {expected_abi}, found {actual_abis or 'no native ABI'}")
            categories: dict[str, dict[str, int]] = {}
            for entry in entries:
                category = classify_entry(entry.filename)
                totals = categories.setdefault(category, {"compressed": 0, "uncompressed": 0, "count": 0})
                totals["compressed"] += entry.compress_size
                totals["uncompressed"] += entry.file_size
                totals["count"] += 1
            largest = sorted(entries, key=lambda entry: entry.compress_size, reverse=True)[:12]
            return {
                "path": path,
                "abi": expected_abi,
                "abis": actual_abis,
                "apk_bytes": path.stat().st_size,
                "sha256": file_sha256(path),
                "entries": len(entries),
                "dex_count": sum(1 for entry in entries if re.fullmatch(r"classes\d*\.dex", entry.filename)),
                "native_count": sum(1 for entry in entries if entry.filename.startswith("lib/") and entry.filename.endswith(".so")),
                "compressed_payload": sum(entry.compress_size for entry in entries),
                "uncompressed_payload": sum(entry.file_size for entry in entries),
                "categories": categories,
                "largest": largest,
            }
    except zipfile.BadZipFile as error:
        raise ValueError(f"{path.name}: not a valid APK/ZIP archive") from error


def render_report(results: list[dict[str, Any]]) -> str:
    lines = [
        "# Luo Apps APK size and composition report",
        "",
        "Generated from the exact APK files prepared for this release. Sizes are measured, not estimated.",
        "",
        "| Package | APK size | ZIP payload (compressed) | Uncompressed payload | DEX | Native libraries | SHA-256 |",
        "|---|---:|---:|---:|---:|---:|---|",
    ]
    for result in results:
        lines.append(
            f"| {result['abi']} ({', '.join(result['abis'])}) | {human_bytes(result['apk_bytes'])} | {human_bytes(result['compressed_payload'])} | "
            f"{human_bytes(result['uncompressed_payload'])} | {result['dex_count']} | {result['native_count']} | {result['sha256']} |"
        )
    for result in results:
        lines.extend(["", f"## {result['abi']} — largest compressed entries", "", "| Entry | Compressed | Uncompressed |", "|---|---:|---:|"])
        for entry in result["largest"]:
            lines.append(f"| {entry.filename} | {human_bytes(entry.compress_size)} | {human_bytes(entry.file_size)} |")
        lines.extend(["", "### Payload categories", "", "| Category | Files | Compressed | Uncompressed |", "|---|---:|---:|---:|"])
        for category, totals in sorted(result["categories"].items(), key=lambda item: item[1]["compressed"], reverse=True):
            lines.append(f"| {category} | {totals['count']} | {human_bytes(totals['compressed'])} | {human_bytes(totals['uncompressed'])} |")
        if result["apk_bytes"] > SIZE_WARNING_BYTES:
            lines.extend(["", f"> Size warning: APK exceeds {human_bytes(SIZE_WARNING_BYTES)}."])
    lines.append("")
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="write the Markdown report to this path")
    parser.add_argument("apks", nargs="+", type=Path)
    args = parser.parse_args()
    try:
        results = [audit_apk(path) for path in sorted(args.apks)]
    except (OSError, ValueError) as error:
        parser.error(str(error))
    report = render_report(results)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(report, encoding="utf-8")
    print(report, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
