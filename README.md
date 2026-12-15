# BeeHive

**On-device AI file intelligence for Android.** BeeHive turns scattered photos, screenshots and documents into a connected, searchable personal knowledge space. It helps you find what you saved, understand how files relate, and decide what to keep without copying or uploading the originals.

After a hackathon, the team photo, slides, ticket and travel receipt may be scattered across the phone. Add them to one BeeHive collection and receive People, Slides & Notes, Tickets and Receipts suggestions. Search for words printed on the receipt even if it is named `IMG_4821.jpg`. Correct a category when BeeHive gets it wrong; the correction survives a rescan.

## Six layers of intelligence

BeeHive's design connects six capabilities into a private, searchable knowledge space:

| Intelligence | Role |
| --- | --- |
| Duplicate | SHA-256 finds exact copies; perceptual hashing flags visually similar files without treating every similar image as disposable. |
| Semantic | OCR, NLP, entity extraction and embeddings make images and documents retrievable by meaning and content. |
| Version | Related document revisions are grouped, with meaningful changes highlighted. |
| Adaptive | Face recognition groups photos by enrolled people, while user corrections refine suggestions. |
| Relational | A local graph links files, people, places and events to reconstruct trips, transactions and projects. |
| Temporal | Dates and schedules become deadline, expiry and travel reminders. |

These capabilities also support sensitive-document detection, intelligent cleanup and an assistant that answers with references to the original files. Battery-aware incremental indexing keeps the work on the device.

## Architecture

The six capabilities connect through a private local index:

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

BeeHive has no network permission. OCR and face models ship in the APK, and collections, corrections and search data stay on the device. Removing an item from a collection or changing its category never deletes the original. Cleanup uses Keep, Review and Delete decisions, with Android confirmation before Trash. Android's storage rules still prevent access to other apps' private directories.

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
