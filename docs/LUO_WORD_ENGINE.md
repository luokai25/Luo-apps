# Luo Word — document engine

Luo Word replaces the standalone Luo Scanner launcher entry. Scanning and OCR remain available as tools inside the document workspace.

## Engine and rendering

The Android app integrates OpenDocument.core 7.15.1 through its MPL-2.0 Android AAR. Luo Word renders documents into an app-private offline workspace and hosts those generated pages in a WebView with JavaScript enabled only for the engine's own editor. File access, content access, mixed content and external document resources are disabled.

The engine's own editing model supplies selection-aware editing, contextual formatting controls, local undo/redo, and format-specific save operations. The Word workspace exposes preset and validated custom font size (4–200 pt), font family and text color controls. PDF text replacement uses a destructive page-region replacement workflow with custom font size (4–96 pt), family, color, bold and italic settings; it is not native PDF text-object editing. Luo Word asks the engine to use document fonts and embed available font resources in the generated preview. If a source font is unavailable or not embedded, the renderer may use a metric-compatible substitute; exact visual fidelity cannot be promised for missing fonts or unsupported format features.

## Current format capability matrix

| Format | Current Luo Word capability |
|---|---|
| PDF | View, annotate, rotate/insert/remove/reorder pages, merge PDFs and permanently redact selected regions. Selected text can be removed or replaced by rewriting its native PDF text-show operand with the active embedded/original font encoding. Selected image XObjects can be deleted, replaced or transformed in the page content stream. Opaque area redaction still rasterizes pages to guarantee source content is removed. Native text edits currently require a unique selection contained in one PDF text-show run; ambiguous repeated phrases and unsupported multi-run selections fail safely. Native object removal/replacement changes the active page content stream, but it is not forensic sanitization of historical bytes or orphaned streams, and replacement text does not reflow the PDF page. Use the separate permanent area-redaction workflow when source content must be irrecoverably removed. |
| DOCX | Edit supported paragraphs, runs, lists, tables, images and comments; preserve supported styles; move, resize and delete supported image frames; save DOCX. Layout controls include document- or section-scoped page geometry/margins and document- or paragraph-scoped spacing, alignment, indents, keep-with-next, page-break-before and widow/orphan controls. Header/footer text and automatic page numbering are document-wide; section-scoped page geometry and paragraph-scoped formatting are independently targetable. Optional native Word Track Changes exports insertion/deletion revisions for simple text paragraphs with a configurable author. |
| PPTX | Edit supported slide text and objects, move/resize/delete supported frames, insert/remove/reorder supported slides, save PPTX. Theme/layout fidelity remains format-dependent. |
| XLSX | Edit supported cells and formulas, formatting, rows/columns and sheets; recalculate and save XLSX. Persistent AutoFilter criteria and stable whole-row sorting are written to worksheet XML. Sorting is deliberately refused when formulas exist anywhere in the workbook or the worksheet contains merged cells, because cross-sheet formula references and merged ranges cannot yet be relocated safely. |
| ODT / ODS / ODP | OpenDocument editing and saving for supported text, sheet and presentation structures; ODT/ODP frame move, resize and delete where geometry is supported. ODS supports persistent table-row sorting and database-range filters for one exact value per column; repeated rows/cells and formula-bearing sort ranges are refused rather than flattened or corrupted. |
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

Permanent PDF redaction is implemented as a destructive raster export: black regions are burned into page pixels and the output contains no selectable source text layer, links, forms, attachments or hidden page objects. Redaction marks persist while navigating the PDF's separate HTML page views. The pre-redaction source is captured in local version history before replacement. PDF signatures can be drawn in Luo Word and placed as PDF stamp annotations. Selected PDF text can be replaced or restyled through permanent page-region replacement, but existing PDF text and image objects still cannot be semantically edited or repositioned as native objects.

DOCX layout controls can target one section or one paragraph, or apply across the document. Page dimensions/orientation, margins, paragraph alignment, indents, spacing, keep-with-next, page-break-before and widow/orphan behavior are represented in native WordprocessingML. A selected section must already exist; blank numeric fields preserve source values. Header/footer text and automatic page-number fields are written to DOCX package parts; unrelated authored paragraphs in the referenced header/footer parts are retained. Replacing or cropping an existing image part is not yet implemented, although supported image frames can be moved, resized and deleted. Native Word Track Changes can be enabled for DOCX export. The adapter compares original and edited paragraph sequences and emits standard insertion/deletion revision markup for simple text paragraphs, preserving paragraph/run properties. Complex paragraphs containing drawings, fields, hyperlinks or other embedded structures are deliberately left untouched. The in-app Review panel remains a concise operation summary; Microsoft Word is the authoritative accept/reject revision interface. XLSX sort/filter operations are applied to the native workbook package at export. Sorting currently requires a continuous complete-row range without formulas or merged cells; formula reference relocation is intentionally not guessed. ODS sorting refuses repeated row/cell structures and formula-bearing sheets. ODS filtering stores one exact-value criterion per column in a persistent database-range filter; clearing one column leaves the other column criteria intact. The app-level sort/filter controls accept an A1 range, column and direction/value; Preview runs the same package transformation before Save. Legacy DOC/XLS/PPT editing and RTF WYSIWYG editing remain outside the current engine's verified capability set. Compatibility instrumentation now exercises DOCX, XLSX, PPTX, ODT, ODS and ODP open/render/save/reopen paths; passing these representative fixtures does not establish perfect fidelity for every Office-suite feature or third-party file.
