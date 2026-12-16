# BeeHive engineering notes

The Android app keeps file references and metadata in Room. It does not copy originals into a collection. MediaStore supplies accessible gallery items; Android's document picker grants access to selected files. The app stores URI permissions when the provider allows it. An unavailable file stays listed with an access warning.

## Local indexing

1. WorkManager lists accessible files and updates changed metadata. A foreground notification shows scan progress.
2. Files with matching sizes and first-block hashes receive a full SHA-256 comparison. Only byte-identical extra copies can enter Delete automatically; one original is retained.
3. Bundled ML Kit recognises text in new or changed images. Kotlin rules suggest document categories and extract dates, amounts, booking references and email addresses. Room FTS indexes filenames, OCR text and corrected categories.
4. OpenCV YuNet finds faces and SFace compares embeddings with local enrolments. The person detail control shows suggested and uncertain matches. Confirming or rejecting a person persists as local feedback. A confirmed single-face photo becomes another reference for that person; a group-photo confirmation tags the photo without adding an ambiguous embedding. Confident or confirmed matches protect the photo.
5. A 64-bit difference hash proposes visually similar images for **Review only**. The item detail can open the matched original for comparison. Appearance cannot authorise deletion. The hash is cached, flat images are excluded, and bounded lookup buckets keep matching responsive on large libraries.
6. From an image's detail sheet, **Find related version** compares cached OCR text with other indexed images. It shows a possible match and lines found only in each file. This is an on-demand comparison, not an automatic version group or a cleanup decision.
7. **Related Files** derives typed links from collection membership, corrected categories, booking references, email addresses and dates. A shared category alone is too weak to show a relationship. Each result names the shared evidence and opens its original.
8. Selected PDFs are rendered in memory and passed through the bundled OCR recogniser one page at a time. The first 12 pages are indexed for search and category suggestions. Whole-device scans still index PDF filenames without reading their contents.

Room migrations add visual fingerprints in v2 and a separate face-analysis stamp in v3 without clearing collections, corrections or cleanup decisions. Enrolling a new face refreshes matching on unchanged images without rerunning OCR. Content changes invalidate cached OCR, face results and image fingerprints; renaming a file does not.

## Decision boundaries

Collection membership and category corrections are independent of cleanup. Camera originals and recognised people stay in Keep unless the user explicitly changes their decision. A past date or visual similarity can suggest Review. Android Trash always requires the platform confirmation dialog.

The OCR rules are intentionally simple and explainable. They can miss text, dates and visual matches; near matches are presented for a human decision. Face thresholds are conservative and still need validation on unseen Samsung group photos. Typed links are derived on demand from the local index rather than stored as a complete knowledge graph. Automatic revision grouping, semantic embeddings, reminders and the assistant are outside this Android build. Some document providers may not offer the seekable file descriptor needed to render a PDF.

## Local development

Copy `.env.example` to `.env` and set `ANDROID_SDK_ROOT`. Run `./scripts/android.sh test` for the Kotlin rules and `./scripts/android.sh build` for the debug APK. The GitHub workflow runs both tasks. The test command uses the local JVM and does not start an emulator.
