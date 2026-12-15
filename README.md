# BeeHive

### On-Device AI File Intelligence for Android

**Find, organise and manage your digital files without giving up control of your data.**

Our phones accumulate thousands of photos, screenshots, forwarded images, receipts and documents. Finding a particular piece of information often means scrolling through endless galleries, remembering filenames or manually opening files one by one.

BeeHive addresses this problem by transforming scattered files into a searchable, organised collection. It combines on-device text recognition, face recognition, intelligent categorisation and safe duplicate detection to make personal file management easier.

Unlike cloud-dependent solutions, BeeHive processes and indexes accessible files locally. Your original files remain in their existing locations, and your search data stays on your device.

---

## Key Features

### 1. Intelligent Content-Based Search

Find files based on what they contain, not just what they are called.

- Search images using recognised text within them.
- Find screenshots, receipts, notes and other image-based information.
- Search by filename and suggested category.
- Discover photos containing previously enrolled people.

For example, imagine receiving a payment confirmation, an address or an important document as a WhatsApp image. Instead of scrolling through months of conversations or gallery entries, search for text visible in the image to locate it.

### 2. Multilingual Text Recognition

Images frequently contain information in different languages and scripts. BeeHive uses on-device OCR to extract text and make image content searchable.

- Recognises text using bundled ML Kit text-recognition models.
- Supports Latin and Devanagari script recognition where the corresponding recogniser is configured.
- Makes text embedded in screenshots and photographs searchable.
- Enables retrieval of information without manually opening individual images.

This is particularly useful for multilingual users who receive documents, notices, receipts and forwarded messages in different scripts.

### 3. On-Device Face Recognition

Finding a photograph of a particular person across thousands of images can be tedious.

BeeHive integrates OpenCV's YuNet and SFace models to support face detection and recognition.

- Detect faces in accessible images.
- Enrol people for subsequent recognition.
- Find photographs containing enrolled individuals.
- Perform face processing locally without cloud-based recognition services.

### 4. Intelligent File Organisation

BeeHive helps bring structure to an otherwise scattered media library.

- Create custom collections for related files.
- Organise files without moving their original copies.
- Receive automatic category suggestions based on lightweight classification rules.
- Correct category assignments manually.
- Preserve user corrections across subsequent scans.

The objective is to combine automated organisation with user control rather than force files into rigid categories.

### 5. Safe Storage Management

Storage cleanup should not come at the cost of accidentally losing important files.

BeeHive separates file organisation from deletion through three states:

| State  | Purpose                                   |
| ------ | ----------------------------------------- |
| Keep   | Files protected from cleanup              |
| Review | Files that require a manual decision      |
| Delete | Exact duplicate copies queued for removal |

Safety guarantees:

- Only byte-for-byte identical extra copies are automatically queued.
- Similar photographs are treated as separate files.
- Changing a file's category or collection never deletes it.
- Moving files to Android Trash always requires system confirmation.

---

## Privacy-First Architecture

Privacy is a fundamental design decision in BeeHive, not an optional feature.

The application follows a local-first approach:

- **No network permission:** The application does not request Android network access.
- **Local processing:** OCR and face recognition run using bundled models.
- **Local indexing:** Search indexes and collections are maintained on the device.
- **Original file preservation:** Files remain in their existing storage locations.
- **No cloud dependency:** File discovery and organisation do not require uploading personal media to external services.

BeeHive works within Android's storage permissions and access framework. It cannot access private directories belonging to other applications.

---

## How It Works

BeeHive combines media indexing with on-device intelligence to create a searchable representation of accessible files.

1. **Scan:** Discover and index accessible photos and videos. Shared downloads and documents can also be granted access.
2. **Analyse:** Extract image text, detect faces and generate category suggestions.
3. **Index:** Maintain searchable metadata and recognised content locally.
4. **Organise:** Create collections and refine category assignments.
5. **Retrieve:** Search by filename, category or recognised image text.
6. **Review:** Identify exact duplicate copies and manage cleanup decisions safely.

PDF files can currently be organised and searched by filename, although their internal text is not indexed.

---

## Technology Stack

| Component         | Technology       |
| ----------------- | ---------------- |
| Platform          | Android          |
| Text Recognition  | Google ML Kit    |
| Face Detection    | OpenCV YuNet     |
| Face Recognition  | OpenCV SFace     |
| Image Processing  | OpenCV           |
| Build Environment | JDK 17, Python 3 |
| Android SDK       | API 35           |

The application bundles its required face models and configured text-recognition models, enabling local processing without relying on remote inference services.

---

## Build and Installation

### Prerequisites

- JDK 17
- Python 3
- Android SDK with API 35
- Android device with USB debugging enabled

### 1. Clone the repository

```bash
git clone https://github.com/Laav10/beehive.git
cd beehive
```

### 2. Configure the environment

```bash
cp .env.example .env
```

Configure `ANDROID_SDK_ROOT` in `.env` to point to your local Android SDK installation.

If multiple Android devices are connected, configure `ADB_SERIAL` to select the intended device.

### 3. Build the application

```bash
./scripts/android.sh build
```

### 4. Install on an Android device

```bash
./scripts/android.sh install
```

The build script verifies the pinned face-recognition models before compilation. Required models and the configured Latin text-recognition model are bundled with the APK.

Environment files, local SDK configurations, signing keys and build outputs are excluded from Git.

---

BeeHive aims to make personal file discovery effortless while keeping data ownership, privacy and user control at the centre of the experience.
