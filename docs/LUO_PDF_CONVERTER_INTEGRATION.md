# Luo PDF + Luo Converter integration plan

This document records the source audit for the supplied `luopdf-source.zip`, `luopdf_build.sh`, `luoconverter_build.sh`, and `luopdf-ROADMAP.md`, and defines how their capabilities fit into Luo Apps without importing their legacy security assumptions.

## Current Luo Apps baseline

Luo Files already contains a useful native subset:

- PDF preview through Android `PdfRenderer`.
- PDF merge, page extraction, custom page ordering, 90-degree clockwise rotation, metadata cleanup, raster compression, and selectable-text extraction.
- Image-to-PDF, PDF-page-to-JPG/PNG/WebP, image-format conversion, and video representative-frame export.
- ZIP creation, browsing, and guarded extraction.
- These features operate through Android document access and preserve source files.

This is not yet equivalent to the supplied Luo PDF scanner or Luo Converter.

## Supplied Luo PDF capabilities

The supplied project is an offline scanner hosted in a WebView, with native Android storage and PDF-writing bridges.

### Source-declared v1.0 and Phase 1

- Live camera capture, automatic page detection, perspective crop, A4/Letter snapping.
- Single/multi-page capture, review grid, reorder, delete, filters, PDF export, sharing, and a local library.
- Blur detection and retake suggestions.
- Before/after comparison.
- Uneven-lighting correction, yellow-paper white balance, paper whitening that preserves handwriting.
- Best-effort finger/edge/background cleanup and book-gutter shadow flattening.
- Document classification for books, receipts, IDs, business cards, whiteboards, and documents.
- Book-spread splitting with configurable LTR/RTL reading order.
- Manual perspective edge/corner handles and re-detection.

The source roadmap marks curved-page dewarping and independent per-edge detection as incomplete and assigns them to Phase 6.

### Remaining roadmap

- Existing-PDF import into the page organizer.
- PDF merge/split/extract, page rotate/duplicate/delete/reorder, compression, and PDF/image conversion.
- PDF preview and richer library categories, tags, folders, favourites, sorting, recents, duplicate detection, batch actions, and OCR-backed full-text search.
- Annotation tools: pen, highlighter, text, arrows, shapes, comments, signatures, date stamps, page numbers, watermarks, and form filling with undo/redo.
- Offline Arabic + English OCR, mixed RTL/LTR handling, searchable PDF, text copy/export.
- Multi-sheet Document Radar capture.
- Parallel translation and curved-page dewarping.

## Supplied Luo Converter capabilities

The supplied converter contains a format catalog and conversion-route graph, with optional engines loaded on demand. Its UI advertises:

- Multi-step conversion where a direct format path is unavailable.
- Image, audio, video, document, PDF, spreadsheet, tabular, structured-data, subtitle, font, SQLite, and archive workflows.
- PDF merge/split/rotate/shrink/text extraction, PDF-to-image, and image-to-PDF.
- Batch rename with numbering/patterns/regex and preview.
- Organizing files by type, month, year, or extension.
- ZIP/unZIP/GZIP and optional libarchive-backed formats.
- Text encoding and line-ending repair.
- File inspection/comparison, true-format detection, metadata, hashes, and storage-by-type analysis.
- A 30-day recoverable Luo Trash workflow.
- Offline processing after the required engines/assets are bundled.

A format being recognized by the catalog does not mean every conversion route is available on every device. Route availability must be surfaced from the actual installed engine set, and codec support must be capability-checked at runtime.

## Security and compatibility gates

Do not copy the legacy hosts verbatim.

The supplied Converter host enables JavaScript, file access, content access, file-URL access, and universal access from file URLs, and exposes a JavaScript interface. Its manifest requests broad legacy storage permissions and targets API 28. These choices are not acceptable for a new Luo Apps integration.

The supplied PDF host blocks navigation and external requests, but still uses a `file://` WebView origin, file access, and a JavaScript bridge. Its camera permission check uses a broad `file:` origin prefix.

Required integration controls:

1. Serve bundled web assets from a fixed HTTPS-style local origin using AndroidX WebKit `WebViewAssetLoader`; deny every other origin and external navigation.
2. Disable WebView file/content access and universal/file-URL cross-origin access. Do not load remote scripts or remote content.
3. Restrict the JavaScript bridge to a small, typed set of operations. Validate every argument, URI, identifier, output name, size, and operation on the native side. Never expose arbitrary filesystem paths, shell commands, or generic file reads/writes.
4. Use Storage Access Framework document/tree URIs and persisted URI grants. Do not request `MANAGE_EXTERNAL_STORAGE` for ordinary conversion.
5. Keep working files in app-private staging. Publish only completed outputs; clean up failed/cancelled partial outputs. Preserve originals unless the user explicitly chooses a reversible trash action.
6. Enforce limits for input size, page count, image dimensions/pixel count, archive entry count, expanded bytes, nesting depth, and conversion duration. Defend against ZIP bombs, path traversal, duplicate names, malformed documents, and decompression exhaustion.
7. Run CPU/file work off the UI thread, report progress, support cancellation, and handle low-memory devices gracefully.
8. Keep camera permission restricted to the exact local app origin and only grant the requested camera resource after Android permission is granted.
9. Inventory all third-party libraries, licenses, notices, and bundled assets before import. Keep their provenance separate from original Luo code.
10. Test on the declared Android API 26–35 range and low-memory devices; never infer device compatibility from desktop tests alone.

## Source validation performed

- All Luo PDF JavaScript asset modules pass Node syntax checks.
- Luo PDF geometry/perspective tests pass.
- Luo PDF Phase 1 image-processing tests pass.
- The detection stress suite was regenerated from the included synthetic-scene generators. At 256, 320, and 400 px analysis sizes, all scenes pass; at 192 px, one shadowed-page case exceeds the corner-error threshold. The full-resolution `detectHQ` capture path passes that same shadowed-page case. Keep this low-resolution preview edge case open rather than claiming a perfect detector.
- The converter engine JavaScript modules and its inline UI script pass Node syntax checks.
- The supplied archives do not include the generated `tests/data` fixtures; they had to be generated locally for the detector test.

These are source-level checks, not Android device tests or proof of every format conversion.

## Integration sequence

### Stage A — Secure foundations

- Add a local asset origin and a minimal, origin-checked WebView host only if the web UI is retained.
- Define a typed native bridge backed by SAF URIs and app-private staging.
- Add resource quotas, cancellation, progress, crash cleanup, and an explicit capability registry.
- Add license/notice inventory and reproducible asset packaging.

### Stage B — Luo PDF in Luo Apps

- Integrate the scanner as a Luo Files document workflow, reusing the supplied offline CV algorithms and page-processing logic.
- Keep camera capture, page organizer, scan review, and PDF export consistent with Luo Apps visual and gesture language.
- Connect the scanner to the existing PDF preview/toolbox rather than creating duplicate PDF engines.
- Add existing-PDF import, annotation, Arabic/English OCR, and library improvements in separate tested milestones.
- Keep Phase 6 curved-page correction marked as future work until implemented and tested.

### Stage C — Luo Converter in Luo Apps

- Extend the existing Files conversion entry point into a route-based converter.
- Port the supplied format catalog and conversion graph, then connect only engines that have passed licensing, security, memory, and device-capability checks.
- Prioritize image/document/PDF workflows, then media codecs, archives, structured data, fonts, and specialist formats.
- Add batch rename, organize, inspect/compare, storage analysis, and reversible trash as integrated Files tools.
- Show unsupported formats and unavailable codecs honestly; never offer a conversion action without a valid route.

### Stage D — Verification and release

- Add deterministic tests for each conversion route and PDF operation, including malformed inputs and cancellation.
- Test large files, low memory, interrupted operations, storage-provider failures, RTL text, and API-level permission behavior.
- Run Android CI and emulator tests, then record physical-device results separately.
- Do not declare feature parity or publish a release until the corresponding gates pass.

## Current status

The existing Luo Files subset remains in place. This audit has not yet imported the supplied scanner or converter code into the Android app. The next implementation work should begin with the secure asset/bridge foundation and the PDF scanner integration, then expand the converter in independently testable engine modules.
