# BeeHive

**On-device AI file intelligence for Android.** BeeHive helps you find the photo, screenshot or document you saved, then decide what to keep. It reads accessible files where they already live; it does not make copies or upload them.

After a hackathon, the team photo, slides, ticket and travel receipt may be scattered across the phone. Add them to one BeeHive collection, then search for words printed on the receipt even if it is named `IMG_4821.jpg`. Correct a category when BeeHive gets it wrong; the correction survives a rescan.

## What works today

The Android prototype runs on a Samsung A23. Its AI runs locally with bundled models:

- **Find by content:** Google ML Kit recognises Latin-script text in images. A local SQLite full-text index searches that text, filenames and categories. Kotlin rules turn OCR evidence into category suggestions; OCR itself does not classify documents.
- **Organise without moving files:** Create virtual collections, add selected files, and correct People, Slides & Notes, Tickets or Receipts labels. Weak evidence remains Unsorted. Selected PDFs can be filed and found by filename; PDF text extraction is still planned.
- **Recognise enrolled people:** OpenCV YuNet detects faces and SFace compares them with locally enrolled references. Several reference photos can be used for one person.
- **Clean up with approval:** SHA-256 identifies exact extra copies. Similar photos remain separate. Keep, Review and Delete decisions are independent of collections and categories. Android asks for confirmation before files enter Trash.

A scan covers media the app can access and files you explicitly select. Android does not allow access to other apps' private directories.

## Where the AI goes next

Our submitted idea connects six capabilities into a private, searchable knowledge space:

| Intelligence | What it adds |
| --- | --- |
| Duplicate | Perceptual hashing to flag visually similar files while keeping meaningful versions distinct. |
| Semantic | NLP, entities and embeddings for natural-language search across images and documents. |
| Version | Groups related document revisions and highlights what changed. |
| Adaptive | Uses face matching and user corrections to improve people groups and suggestions. |
| Relational | Connects files, people, places and events to reconstruct trips, transactions and projects. |
| Temporal | Extracts deadlines, expiry dates and travel plans for contextual reminders. |

The longer-term experience also includes sensitive-document detection and an assistant that answers with links back to the original files. Perceptual similarity, embeddings, version comparison, the graph, reminders and the assistant are planned; they are not in the current APK.

## Architecture

This diagram shows the **target** system, including the capabilities planned after the prototype.

```mermaid
flowchart TB
    A["Accessible photos, screenshots and selected files<br/>Originals stay in place"] --> B["Battery-aware, on-device indexing"]

    B --> D["1. Duplicate intelligence<br/>SHA-256 + perceptual similarity"]
    B --> S["2. Semantic intelligence<br/>OCR + NLP + entities + embeddings"]
    B --> V["3. Version intelligence<br/>Related revisions + meaningful changes"]
    B --> P["4. Adaptive intelligence<br/>Face matching + user corrections"]

    S --> R["5. Relational intelligence<br/>Files, people, places and events graph"]
    P --> R
    V --> R
    S --> T["6. Temporal intelligence<br/>Deadlines, expiry dates and travel schedules"]

    D --> I[("Private local index")]
    S --> I
    V --> I
    P --> I
    R --> I
    T --> I

    I --> C["Collections + natural-language search"]
    I --> K["Keep / Review / Delete<br/>Approval-based cleanup"]
    I --> Q["Source-linked assistant<br/>Sensitive-document alerts"]
    T --> M["Contextual reminders"]
    K --> X["Android Trash confirmation"]
```

## Privacy and control

BeeHive has no network permission. Its OCR and face models ship in the APK, and collections, corrections and search data stay on the device. Removing an item from a collection or changing its category never deletes the original. Cleanup is a separate, approval-based action.

## Screenshots

Captured on the Samsung A23 with real media. They show the library and the current Review and Delete decisions.

<p>
  <img src="docs/screenshots/library.png" alt="BeeHive device library" width="260">
  <img src="docs/screenshots/review.png" alt="BeeHive Review tab" width="260">
  <img src="docs/screenshots/delete.png" alt="BeeHive exact duplicate cleanup tab" width="260">
</p>

## Build and install

Requires JDK 17, Python 3, Android SDK API 35 and an Android device with debugging enabled.

```bash
git clone https://github.com/Laav10/beehive.git
cd beehive
cp .env.example .env
# Set ANDROID_SDK_ROOT in .env; set ADB_SERIAL if needed.
./scripts/android.sh build
./scripts/android.sh install
```

The build script verifies the pinned YuNet and SFace model files. Version 0.6 was built and installed on the Samsung A23. `.env`, local SDK settings, signing keys and build outputs are excluded from Git.
