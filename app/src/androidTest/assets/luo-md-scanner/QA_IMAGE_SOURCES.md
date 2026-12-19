# Luo MD Scanner QA image fixtures

These images are test-only assets under `app/src/androidTest/assets/luo-md-scanner/`. They are base64-wrapped so they can be read by Android instrumentation tests and decoded into JPEG bytes at runtime.

- `pd_english.jpg.b64`: “Test OCR document 2.jpg”, a public-domain scan of an 1837 page. Source: https://commons.wikimedia.org/wiki/File:Test_OCR_document_2.jpg (Public Domain Mark 1.0).
- `mixed_layout.jpg.b64`: Figure 1 from “Document Image Shadow Removal Based on Illumination Correction Method”, *Algorithms* (MDPI). Source: https://www.mdpi.com/algorithms/algorithms-18-00468 . MDPI *Algorithms* articles are CC BY 4.0; attribution is retained here.
- `photo_scene.jpg.b64`: Unsplash landscape photograph used as a negative/no-text OCR input. Source: https://unsplash.com/license .

These fixtures test printed English, complex page layout, and non-document photography. Arabic OCR remains covered by the synthetic bilingual instrumentation test and separate public-web Arabic print/handwriting QA runs.
