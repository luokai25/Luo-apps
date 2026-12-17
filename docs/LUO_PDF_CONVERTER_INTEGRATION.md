# Luo PDF + Luo Converter integration plan

This document records the source audit for the supplied `luopdf-source.zip`, `luopdf_build.sh`, `luoconverter_build.sh`, and `luopdf-ROADMAP.md`, and defines how their capabilities fit into Luo Apps without importing their legacy security assumptions.

## Current Luo Apps baseline

Luo Apps already contains a native scanner and a meaningful native PDF/files subset:

- `DocumentScanActivity.kt` provides CameraX capture, image import, automatic page-edge detection through the Kotlin `LuoDocumentEdgeDetector`, manual four-corner adjustment, perspective crop, Original/Magic/Gray/B&W/Adaptive filters, multi-page capture (up to 12 pages), page removal, and PDF export.
- The scanner bounds output dimensions and total retained page pixels to limit memory pressure.
- The scanner now includes explicit page-order controls in its thumbnail organizer.
- `FilesActivity.kt` provides PDF preview through Android `PdfRenderer`, PDF toolbox actions, image-to-PDF, PDF-page-to-JPG/PNG/WebP, image-format conversion, and video representative-frame export.
- Files also includes ZIP creation/browsing and guarded extraction, plus SAF-based file operations.

The existing implementation is native Compose/CameraX/Android APIs. It does **not** embed the supplied legacy WebView host. However, it is not yet feature-equivalent to the full supplied Luo PDF source or the full Luo Converter catalog.

## Luo MD Scanner — separate Markdown workflow

Luo MD Scanner is a dedicated batch OCR application, separate from the PDF-oriented Document Scan workflow. It captures or imports up to 300 page images, preserves a reorderable page sequence, provides visual thumbnails, supports editable Markdown output, and exports `.md` files through Android's Storage Access Framework. The Arabic + English mode uses bundled Tesseract 5 `ara` and `eng` fast models offline; the English Fast mode uses bundled ML Kit Latin recognition. OCR runs sequentially with one page bitmap at a time to bound memory. Per-page failures are preserved as explicit placeholders rather than silently disappearing. Remaining validation includes Android CI, camera/import/export device testing, Arabic text quality and large-batch performance. Session recovery, retry of individual failed pages, and richer document structure are future enhancements.

## Supplied Luo PDF capabilities

The supplied project is an offline scanner hosted in a WebView, with native Android storage and PDF-writing bridges. Luo Apps has already ported part of its detection/capture workflow into native Kotlin/Compose; the remaining work is feature parity and algorithm validation, not a first-time scanner import.

### Source-declared v1.0 and Phase 1

- Live camera capture, automatic page detection, perspective crop, A4/Letter snapping.
- Single/multi-page capture, review grid, reorder, delete, filters, PDF export, sharing, and a local library. The current Luo Apps scanner already covers capture/import, manual corner adjustment, five basic filters, up to 12 pages, reorder/remove, and PDF export, but does not yet match the source's full organizer/library.
- Blur detection and retake suggestions — now ported as a bounded native sharpness estimate with a non-blocking retake warning; JVM tests cover crisp, softened and blank-page cases, and Android CI #386 passed unit tests, emulator instrumentation, APK build and artifact upload. Physical-device threshold validation remains outstanding.
- Processed-page preview — now available on demand before adding a page. It renders the selected corners and filter off the UI thread, displays the actual perspective-cropped output in a modal preview, and recycles the temporary bitmap when dismissed. Preview rendering blocks page replacement/addition while its source bitmap is in use; Android CI validation is pending.
- Uneven-lighting correction and yellow-paper white balance — a first native Paper filter is now implemented. It estimates restrained per-channel gains from brighter paper pixels and flattens broad illumination changes using a bounded low-resolution luminance grid while retaining color and dark ink. This is a conservative first pass, not yet a validated replacement for advanced document restoration; synthetic JVM tests and Android CI are pending, and physical scans across warm/cool lighting still need review.
- Best-effort finger/edge/background cleanup and book-gutter shadow flattening — not yet ported to the current native scanner.
- Document classification for books, receipts, IDs, business cards, whiteboards, and documents — not yet ported.
- Book-spread splitting with configurable LTR/RTL reading order — not yet ported.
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

- The source catalog contains **536 canonical format entries**, **950 recognized extensions**, and **23 categories**. These are catalog/recognition counts, not a promise that all formats have a working conversion route on Android.
- Its 16 JavaScript engine modules cover archive, catalog, conversion graph, document read/write, FFmpeg runner/worker, fonts, geographic data, media, 3D mesh, scan, SQLite, subtitles, tables, and structured data.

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
- The supplied archive omits generated `tests/data` binary fixtures. Running its detector stress test requires generating both image metadata and matching RGBA files; the supplied generators do not create the complete expected fixture set in one command. The first combined regeneration attempt produced substantial detector corner-error failures across the generated scenes, so detector parity is **not** currently verified by that stress suite.
- The current native Kotlin detector is a separate port and needs its own deterministic Android/JVM test fixtures before its accuracy can be claimed.
- All 16 extracted converter engine JavaScript modules pass Node syntax checks; the inline UI script also passes syntax checks.

These are source-level checks, not Android device tests or proof of every format conversion.

## Integration sequence

### Stage A — Secure foundations

- Add a local asset origin and a minimal, origin-checked WebView host only if the web UI is retained.
- Define a typed native bridge backed by SAF URIs and app-private staging.
- Add resource quotas, cancellation, progress, crash cleanup, and an explicit capability registry.
- Add license/notice inventory and reproducible asset packaging.

### Stage B — Luo PDF in Luo Apps

- Continue the existing native scanner rather than importing the old WebView host. Port and validate source algorithms individually against deterministic fixtures.
- Complete scanner quality features: before/after review, illumination flattening, yellow-paper correction, finger/edge cleanup, document classification, book-spread split and RTL/LTR order. The first blur/retake warning port is implemented; validate it in CI and on physical devices before release.
- Add drag-gesture reorder, page rotation/duplicate, scan resume/recovery, and a richer document library without duplicating the existing Files PDF engine.
- Add existing-PDF page import, annotation, Arabic/English OCR, and full-text library search in separate tested milestones.
- Keep Phase 6 curved-page correction marked as future work until implemented and tested.

### Stage C — Luo Converter in Luo Apps

- Extend the existing Files conversion entry point into a route-based converter. The first explicit planner now classifies mixed image/PDF/video/unsupported selections and prevents silent omission; image/PDF/video conversions still use the existing native Android implementations.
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

The scanner and PDF subset are already native features in Luo Apps; the scanner organizer supports page reordering, and the first native blur/retake warning has been added with bounded image analysis. Android CI #386 passed unit tests, emulator instrumentation, debug APK build and artifact upload; physical-device scanner validation remains required. The Files conversion planner now handles mixed selections explicitly, and Android CI #389 is validating that milestone. The supplied legacy WebView hosts remain excluded because of their broad file access, file-URL origin, JavaScript bridge surface, and legacy storage permissions. The next scanner work is a feature-parity port with reliable detector fixtures, while Luo Converter remains a separate route/engine integration. The converter source has not yet been imported into the Android app.
