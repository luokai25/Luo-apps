# Luo Word — document engine

Luo Word replaces the standalone Luo Scanner launcher entry. Scanning and OCR remain available as tools inside the document workspace.

## Engine and rendering

The Android app integrates OpenDocument.core 7.15.1 through its MPL-2.0 Android AAR. Luo Word renders documents into an app-private offline workspace and hosts those generated pages in a WebView with JavaScript enabled only for the engine's own editor. File access, content access, mixed content and external document resources are disabled.

The engine's own editing model supplies selection-aware editing, contextual formatting controls, local undo/redo, and format-specific save operations. The Word workspace exposes preset and validated custom font size (4–200 pt), font family and text color controls. PDF text replacement uses a destructive page-region replacement workflow with custom font size (4–96 pt), family, color, bold and italic settings; it is not native PDF text-object editing. Luo Word asks the engine to use document fonts and embed available font resources in the generated preview. If a source font is unavailable or not embedded, the renderer may use a metric-compatible substitute; exact visual fidelity cannot be promised for missing fonts or unsupported format features.

## Current format capability matrix

| Format | Current Luo Word capability |
|---|---|
| PDF | View, highlight, underline, freehand ink, rotate/insert/remove/reorder pages, merge PDFs, and permanently redact selected page regions. Permanent redaction rasterizes the final pages into a new PDF so the original text layer and hidden objects are not retained. Existing PDF text/image objects are not yet semantically editable. |
| DOCX | Edit supported paragraphs, runs, lists, tables, images and comments; preserve supported styles; save DOCX. |
| PPTX | Edit supported slide text and objects, insert/remove/reorder supported slides, save PPTX. Theme/layout fidelity remains format-dependent. |
| XLSX | Edit supported cells and formulas, formatting, rows/columns and sheets; recalculate and save XLSX. |
| ODT / ODS / ODP | OpenDocument editing and saving for supported text, sheet and presentation structures. |
| DOC / XLS / PPT | Preview/read-only compatibility. The legacy binary formats are not editable/savable in this engine version. |
| TXT / Markdown / CSV | Editable and savable, subject to the format's structure. |
| RTF | Editable source mode with RTF header validation; not yet a rich-text WYSIWYG adapter. |
| JSON / XML | Editable source mode with syntax validation and secure XML parsing. |
| HTML | Editable source mode with a sandboxed preview; scripts and remote resources are blocked. |
| Images | Image preview. |
| ZIP / JAR / APK | Local archive entry listing without extraction. |
| RAR / 7z / TAR / GZIP | Safe metadata-only preview; archive extraction is not supported. |
| Audio / video | Local HTML5 playback controls; actual codecs depend on Android WebView support. |


The engine reports concrete file capabilities at runtime. A format being recognized is not treated as proof that it can be edited or saved.

## Review, history and export

- The Review panel summarizes the live edit operation log and PDF annotation marks as additions, removals and revisions. This is an app-level review summary, not native Microsoft Word Track Changes markup.
- Version history stores local snapshots before a successful save, with a 12-version and 96 MB retention ceiling per document identity. Restore opens the selected snapshot as the current working copy.
- Export Preview opens the exact bytes produced by the save pipeline in a read-only Luo Word session.
- Save applies the engine's operation envelope to a fresh copy of the last saved source. The live editor log is committed only after the selected destination has been written successfully, so a cancelled or failed export can be retried without replaying changes twice.

## Explicit remaining gaps

Permanent PDF redaction is implemented as a destructive raster export: black regions are burned into page pixels and the output contains no selectable source text layer, links, forms, attachments or hidden page objects. Redaction marks persist while navigating the PDF's separate HTML page views. The pre-redaction source is captured in local version history before replacement. PDF signatures can be drawn in Luo Word and placed as PDF stamp annotations. The redacted output is not a substitute for semantic editing: existing PDF text and image objects still cannot be individually edited or repositioned as native objects. Native Microsoft Word Track Changes markup, semantic editing of existing PDF text/image objects, and some legacy Office editing remain outside the current engine's verified capability set. RTF editing is source-mode rather than full WYSIWYG.
