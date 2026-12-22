# Third-party notices

## PdfBox-Android

Luo Files uses com.dineshdev:pdfbox-android:2.0.27.1, a security-hardened Android fork of Apache PDFBox.

- Project: https://github.com/idineshgovind/PdfBox-Android
- License: Apache License 2.0
- Maven Central: https://central.sonatype.com/artifact/com.dineshdev/pdfbox-android
- The PDFBox Android fork retains the com.tom_roush.pdfbox Java package namespace.
- Luo Apps uses the library locally for PDF page merging, extraction, rotation and selectable-text extraction. User files are processed on-device; the app does not upload PDF contents to a service.

The library's license and upstream notices remain applicable. This notice supplements, and does not replace, the upstream LICENSE and NOTICE files.


## Tesseract4Android

Luo MD Scanner uses `cz.adaptech.tesseract4android:tesseract4android:4.9.0`, an Android binding for Tesseract OCR 5.5.1 and Leptonica 1.85.0.

- Project: https://github.com/adaptech-cz/Tesseract4Android
- License: Apache License 2.0 (see upstream project for bundled dependency notices).
- Artifact: https://jitpack.io/

## Tesseract fast language data

Luo MD Scanner bundles `ara.traineddata` and `eng.traineddata` from the official Tesseract `tessdata_fast` project.

- Project: https://github.com/tesseract-ocr/tessdata_fast
- License: Apache License 2.0.
- Model files are copied into the app's private files directory on first Arabic + English OCR use and remain on-device.


## OpenDocument.core

Luo Word integrates the Android AAR `app.opendocument:odr-core-android:7.15.1` from OpenDocument.core.

- Project: https://github.com/opendocument-app/OpenDocument.core
- License: Mozilla Public License 2.0 (MPL-2.0).
- The library provides native document decoding/rendering and format-aware editing for supported OpenDocument and Office Open XML formats, plus PDF annotation/page operations and previews for other supported file types.
- Luo Word uses the library locally. Document bytes are copied to the app-private workspace for rendering and editing; the WebView is restricted to the generated local workspace and external document content is disabled.
- The library's MPL-2.0 terms and its bundled third-party notices remain applicable. This notice supplements, and does not replace, the upstream license and notices.
