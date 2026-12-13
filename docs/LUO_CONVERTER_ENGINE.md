# Luo Converter — Verified Conversion Route Engine

Status: Implementation specification. Owner: Luo Files. Principle: advertise only conversions with a tested, available execution route.

## Why a route engine is needed

The supplied Converter catalog lists many formats and extensions. A recognized extension does not prove that this build can decode, encode or safely transform the file. The UI must not imply every catalog entry is a working conversion.

Separate format recognition, capability discovery, route planning, execution and output verification. Catalog-only formats are recognized-but-unsupported, never convertible.

## Operation descriptor

Each available operation declares:
- stable operation ID and implementation version;
- accepted canonical input and produced canonical output formats;
- required decoder, encoder or platform capability;
- lossless/lossy classification and metadata policy;
- streaming or rasterization behavior;
- byte, page, pixel, frame and duration limits;
- minimum Android API and optional hardware requirement;
- cancellation support;
- third-party license/provenance identifier.

Formats use canonical identifiers. Extensions and MIME types are aliases and may be ambiguous.

## Route planning

Represent available operations as a directed graph. An edge exists only when its implementation is packaged and all required capabilities are available.

1. Resolve source format using provider MIME, extension and content signature; reject conflicting evidence instead of guessing.
2. Normalize the requested target.
3. Enumerate only edges whose preconditions and resource constraints are satisfied.
4. Prefer fewer transformations, then lossless routes, then lower measured cost.
5. Reject cycles and cap route depth.
6. Return explicit unsupported when no verified route exists.

Never silently chain a lossy intermediate when a direct route exists. Never claim metadata preservation without tests.

## Execution contract

Use SAF content URIs and ContentResolver streams. Stage privately when random access is required. Enforce limits before expensive allocation. Use bounded buffers and checked arithmetic. Make operations cancellable and close streams/bitmaps/native handles in finally blocks. Preserve the source. Generate a safe unique destination. Verify staged output before publication and remove failed partial output. Disclose lossiness and affected properties.

## PDF rules

Keep PDF operations separate from generic codecs. Distinguish vector-preserving merge/extract/reorder/rotate/metadata cleanup from raster compression. Label raster compression as lossy and disclose flattening of text selection, vector sharpness and form fields. Keep page, byte and total-pixel limits explicit. Extracting selectable text is not OCR. Do not import the legacy WebView host or broad file-access bridge.

## Current baseline

Luo Files already contains native image-format conversion, PDF preview/toolbox actions, image-to-PDF, PDF-page raster export, video representative-frame export and ZIP creation/browsing/extraction. This is the verified starting set only to the extent existing tests and CI cover it; this document does not expand supported formats by inference.


## Reliability hardening added in this milestone

- Video representative-frame extraction is advertised only for JPG output. Other requested targets receive an explicit unsupported reason rather than silently producing a differently named format.
- Android 8.1+ uses the scaled frame decoder with a 1920-pixel edge and 3,686,400-pixel ceiling. Android 8.0 uses the unscaled decoder only when source metadata fits those same limits; otherwise extraction is rejected before frame allocation.
- Conversion batches isolate per-file failures, preserve completed outputs, propagate cancellation, and show a small number of actionable failure details instead of aborting the whole selection on the first malformed item.
- Image, PDF, and video outputs are reopened and checked against their expected container signature before they are counted as successful. Failed signature checks remove the staged output.
- PDF page export rolls back all pages produced for the current PDF if a later page fails or cancellation occurs. Earlier completed files in the batch remain intact.

These are implementation safeguards, not a claim that every input codec or provider has been validated. Device/provider integration coverage remains necessary for SAF edge cases and real-world media files.

## Tests

For every route: valid signature; MIME/extension mismatch; malformed/truncated input; zero-byte and oversized input; boundary and max-plus-one dimensions/pages/frames; cancellation during read/transform/write; low-storage/provider failure; destination collision; output signature and independent reopen; metadata/orientation; source unchanged.

For planning: direct route preference; lossless preference; unavailable codec removes edge; unsupported/ambiguous input does not guess; cycles and excessive depth rejected.

## Dependency gate

Every codec requires pinned version, maintained upstream, security and API/ABI review, license compatibility, reproducible build and a notice entry. FFmpeg, PDF engines and image codecs require individual review; no blanket license assumption is valid.
