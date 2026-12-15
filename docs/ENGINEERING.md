# BeeHive engineering notes

The Android app keeps file references and metadata in Room. It does not copy originals into a collection. MediaStore supplies accessible gallery items; Android's document picker grants access to selected files. The app stores URI permissions when the provider allows it. An unavailable file stays listed with an access warning.

## Local indexing

1. WorkManager lists accessible files and updates changed metadata. A foreground notification shows scan progress.
2. Files with matching sizes and first-block hashes receive a full SHA-256 comparison. Only byte-identical extra copies can enter Delete automatically; one original is retained.
3. Bundled ML Kit recognises text in new or changed images. Kotlin rules suggest document categories and extract dates, amounts, booking references and email addresses. Room FTS indexes filenames, OCR text and corrected categories.
4. OpenCV YuNet finds faces and SFace compares embeddings with local enrolments. A confident match protects a photo; uncertain faces require review.
5. A 64-bit difference hash proposes visually similar images for **Review only**. The item detail can open the matched original for comparison. Appearance cannot authorise deletion. The hash is cached, flat images are excluded, and bounded lookup buckets keep matching responsive on large libraries.
6. From an image's detail sheet, **Find related version** compares cached OCR text with other indexed images. It shows a possible match and lines found only in each file. This is an on-demand comparison, not an automatic version group or a cleanup decision.

The Room v1 → v2 migration adds the visual fingerprint column without clearing collections, corrections or cleanup decisions. Existing images receive fingerprints during a later scan. Content changes invalidate cached OCR and image fingerprints; renaming a file does not.

## Decision boundaries

Collection membership and category corrections are independent of cleanup. Camera originals and recognised people stay in Keep unless the user explicitly changes their decision. A past date or visual similarity can suggest Review. Android Trash always requires the platform confirmation dialog.

The OCR rules are intentionally simple and explainable. They can miss text, dates and visual matches; near matches are presented for a human decision. PDF contents, automatic revision grouping, semantic embeddings, the knowledge graph, reminders and the assistant are outside this Android build.

## Local development

Copy `.env.example` to `.env` and set `ANDROID_SDK_ROOT`. Run `./scripts/android.sh test` for the Kotlin rules and `./scripts/android.sh build` for the debug APK. The GitHub workflow runs both tasks. The test command uses the local JVM and does not start an emulator.
