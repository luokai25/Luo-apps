# Luo MD Scanner QA image fixtures

These images are test-only assets under `app/src/androidTest/assets/luo-md-scanner/`. They are base64-wrapped so they can be read by Android instrumentation tests and decoded into JPEG bytes at runtime.

- `pd_english.jpg.b64`: “Test OCR document 2.jpg”, a scan of a page from Charles Ball, *Slavery in the United States* (1837), page 69. Wikimedia Commons identifies the scan as public domain; Public Domain Mark 1.0. Source: https://commons.wikimedia.org/wiki/File:Test_OCR_document_2.jpg . License: https://creativecommons.org/publicdomain/mark/1.0/.
- `mixed_layout.jpg.b64`: Figure 1 from Depeng Gao, Wenjie Liu, Shuxi Chen, Jianlin Qiu, Xiangxiang Mei and Bingshu Wang, “Document Image Shadow Removal Based on Illumination Correction Method”, *Algorithms* 18(8), 468 (2025), DOI: 10.3390/a18080468. Reused under CC BY 4.0 with attribution. Source: https://www.mdpi.com/1999-4893/18/8/468 . License: https://creativecommons.org/licenses/by/4.0/.
- `photo_scene.jpg.b64`: Unsplash landscape photograph used as a negative/no-text OCR input. The branch did not preserve the individual photo page; the Unsplash License permits reuse without attribution. License: https://unsplash.com/license .

These fixtures test printed English, complex page layout, and non-document photography. Arabic OCR remains covered by the synthetic bilingual instrumentation test and separate public-web Arabic print/handwriting QA runs.
