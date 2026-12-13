# Luo Document Viewing and Import

## Product goal

PDF and Word documents should open inside Luo Apps without requiring an external viewer. Luo Files is the system-level file browser and document entry point; Luo Notes is the reading, annotation, and content-capture workspace.

## Current baseline (verified on feat/luo-platform-engineering-foundation)

- Luo Files and Luo Notes now share one internal PDF page-rendering engine backed by Android `PdfRenderer`. It renders one page at a time and caps the longest edge at 1,800 px and the bitmap at 3 million pixels; each screen retains its own navigation and lifecycle handling.
- Luo Files routes `.docx`, `.pptx`, and `.xlsx` to a bounded Office text-preview path. OOXML text extraction uses a namespace-aware SAX parser with DTD and external-entity processing disabled, rather than regex over raw XML. DOCX extraction preserves paragraph, explicit line-break, tab, and table-cell/row boundaries. This remains a text preview, not a faithful page-layout renderer.
- Luo Notes can export notes to PDF and DOCX. It now has an in-app document picker for PDF and DOCX: PDF pages render internally one at a time, and DOCX text is extracted with bounded ZIP reads plus the hardened XML parser. DOCX text can be explicitly imported as a new note; the original document remains unchanged.
- The existing generic preview has an explicit external-app action. It must remain opt-in and must not be the default for supported formats.

## Shared document experience

The PDF page-rendering engine and compact page controls are shared by Luo Files and Luo Notes. Both support Previous/Next, a page scrubber that renders only after the user releases the slider, and bounded pinch-to-zoom/pan (up to 4×) that resets on page changes. The scrubber avoids repeated bitmap allocations while dragging. A unified viewer surface remains a separate follow-up; current screens retain their own dialog and lifecycle handling.

### PDF
- Open from a Files row, Notes import action, Android document picker, or an in-app share/open action.
- Render one page at a time with bounded bitmap dimensions; never decode all pages into memory.
- Previous/next page, page count, fit-to-width, pinch zoom, and quick page navigation.
- Searchable text when extraction is reliable; scanned pages remain viewable and can be handed to Luo PDF OCR when available.
- Handle encrypted, malformed, zero-page, and provider read failures with actionable in-app messages.
- Release PdfRenderer, descriptors, and bitmaps on page changes and lifecycle disposal.

### Word
- Initial supported format: DOCX (OOXML). Legacy binary DOC is a separate future capability and must not be presented as supported.
- Internal read-only document layout is the target. The current hardened extractor returns plain text only; preserving headings, emphasis, lists, tables, hyperlinks, and mixed RTL/LTR layout remains future viewer work.
- Never load DOCX through a remote office conversion service or a general-purpose WebView.
- Treat DOCX as an untrusted ZIP container: cap archive entries and expanded bytes, read only approved OOXML parts, reject path traversal, ignore external relationships, disable DTD/entities, and fail closed on encrypted or malformed packages.
- Import-to-Notes is a separate explicit action that creates a new note from extracted text. It must not silently replace an existing note or mutate the source document.

### Luo Notes integration
- Notes home now has an `Open document` action for PDF and DOCX. PDF opens in an internal page preview; DOCX opens in a read-only text preview.
- PDF pages are rendered by the shared internal PDF page engine. DOCX opens in a read-only text preview; full Word layout rendering is not implemented yet.
- `Import as note` creates a new note with the original filename as its title and extracted text as its body. This is an explicit user action; the source document is not modified.
- Keep the original document URI and content unchanged.
- Show a clear distinction between read-only document view and editable note content.

### File handling and privacy
- Use Storage Access Framework URIs and the minimum URI grants needed; do not add broad storage permissions for document viewing.
- Persist URI permission only when the user explicitly imports or saves a document reference for later.
- No automatic external-app handoff. The existing “Open with another app” remains a deliberate secondary action.
- No silent cloud upload, telemetry of document contents, or background indexing without consent.

## Delivery gates

1. Hardened OOXML XML text extraction with unit tests for DOCX paragraphs, PPTX text, XLSX values, Arabic text, malformed XML, DTD/external-entity rejection, and the 2 MB XML-part cap. Luo Notes now has an in-app PDF/DOCX picker and preview; ZIP-level unit tests, missing-part handling, and lifecycle instrumentation remain follow-up gates.
2. Shared memory-bounded PDF page renderer is implemented; a unified viewer surface, pinch zoom, search, and dedicated lifecycle/resource tests remain future work.
3. Luo Files entry point and explicit external-open fallback.
4. Luo Notes document picker, internal viewer entry point, and confirmed import-to-new-note flow.
5. Android instrumentation on API 26 and API 35; manual device verification on a low-memory Android phone.
6. Verify third-party dependency licenses before adding any rendering library. Prefer Android platform PDF rendering and a small, audited OOXML reader over a large embedded office suite for the first release.

## Honest capability labels

- PDF: internal page rendering.
- DOCX: internal read-only text preview with structural separators; not a faithful page-layout renderer.
- DOC: unsupported until a dedicated parser is added.
- XLSX/PPTX: do not claim full rendering until their individual viewers pass the same gates.
