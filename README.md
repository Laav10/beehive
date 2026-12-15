# Gallery Keeper

Gallery Keeper helps you find photos, screenshots, and selected files on Android. It keeps collections and search data on the phone; the original files stay where they are.

## How it works

**Scan device** indexes accessible photos and videos. You can also grant access to shared downloads and documents. Create a collection, add files, then search it by name, category, or text found in an image. The app uses bundled ML Kit for text recognition and OpenCV YuNet and SFace for enrolled people. Category suggestions come from simple rules, and your corrections survive rescans. PDFs can be filed and found by name, but their text is not indexed yet.

Cleanup is separate from filing. **Keep** holds protected files, **Review** needs your decision, and **Delete** is a queue. Only a byte-for-byte extra copy is automatically queued. Similar photos are kept separate. Sending files to Android Trash always requires system confirmation; changing a category or collection never deletes a file.

## Build and install

You need JDK 17, Python 3, and an Android SDK with API 35. Copy `.env.example` to `.env` and set `ANDROID_SDK_ROOT` for your computer. Set `ADB_SERIAL` only if adb sees more than one device.

```sh
cp .env.example .env
./scripts/android.sh build
./scripts/android.sh install
```

The build script checks the pinned face models before building. The APK bundles those models and the Latin text recogniser, and the app has no network permission. `.env`, local SDK files, signing keys, and build output are excluded from Git.

## Status

Version 0.4 compiled and was installed on a Samsung A23. The updated app was not opened or runtime-tested at the user's request. A previous real-media scan found 15 exact extra copies among 39,140 gallery items. Android does not expose other apps' private directories to this app.
