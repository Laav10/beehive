package dev.beehive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.ContentUris
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.security.MessageDigest
import java.util.Locale

open class DeviceScanWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private data class MediaEntry(val uri: Uri, val name: String, val mime: String,
                                  val size: Long, val modified: Long, val path: String,
                                  val mediaUri: String? = null, val volume: String = "external_primary")
    private val db by lazy { Library.open(applicationContext) }
    private val dao by lazy { db.dao() }
    private val reader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val engine by lazy { FaceEngine(applicationContext) }
    private val friends by lazy { applicationContext.getSharedPreferences("friends", Context.MODE_PRIVATE) }

    private fun foreground(message: String, percent: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("beehive_scan", "BeeHive scanning",
            NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(applicationContext, "beehive_scan")
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("BeeHive")
            .setContentText(message)
            .setContentIntent(PendingIntent.getActivity(applicationContext, 83,
                Intent(applicationContext, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(83, notification, type)
    }

    companion object {
        const val NAME = "gallery_device_scan"
        fun enqueue(context: Context, replace: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<DeviceScanWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        }
    }

    private fun mediaEntries(): List<MediaEntry> {
        val found = ArrayList<MediaEntry>()
        var failedQueries = 0
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.VOLUME_NAME)
        for ((image, collection) in listOf(
            true to MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            false to MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        )) {
            runCatching {
                applicationContext.contentResolver.query(collection, projection,
                    "${MediaStore.MediaColumns.IS_TRASHED} = 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                    null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val path = cursor.getString(5) ?: ""
                        val volume = cursor.getString(6) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                        val actualCollection = if (image)
                            MediaStore.Images.Media.getContentUri(volume)
                        else MediaStore.Video.Media.getContentUri(volume)
                        val itemUri = ContentUris.withAppendedId(actualCollection, id)
                        found += MediaEntry(itemUri,
                            cursor.getString(1) ?: "Untitled",
                            cursor.getString(2) ?: "application/octet-stream",
                            if (cursor.isNull(3)) -1 else cursor.getLong(3),
                            if (cursor.isNull(4)) -1 else cursor.getLong(4) * 1000L,
                            path, itemUri.toString(), volume)
                    }
                }
            }.onFailure { failedQueries++ }
        }
        if (failedQueries == 2) throw SecurityException("Gallery access is unavailable")
        return found.distinctBy { it.uri.toString() }
    }

    private fun sharedRoots(): List<File> {
        val roots = linkedSetOf(Environment.getExternalStorageDirectory())
        for (dir in applicationContext.getExternalFilesDirs(null)) {
            val path = dir?.absolutePath ?: continue
            val root = path.substringBefore("/Android/data/")
            if (root != path) roots += File(root)
        }
        return roots.filter { it.isDirectory }
    }

    private fun sharedFileEntries(media: List<MediaEntry>): List<MediaEntry> {
        val roots = sharedRoots()
        val primary = Environment.getExternalStorageDirectory()
        val mediaPaths = media.mapTo(HashSet()) { entry ->
            val root = roots.firstOrNull { it.name.equals(entry.volume, true) } ?: primary
            File(root, entry.path + entry.name).canonicalPath
        }
        val found = ArrayList<MediaEntry>()
        for (root in roots) {
            root.walkTopDown().onEnter { dir ->
                val path = dir.absolutePath
                !path.contains("/Android/data/") && !path.endsWith("/Android/data") &&
                    !path.contains("/Android/obb/") && !path.endsWith("/Android/obb") &&
                    dir.name != ".thumbnails"
            }.onFail { _, _ -> }.forEach { file ->
                if (!file.isFile || file.canonicalPath in mediaPaths) return@forEach
                val extension = file.extension.lowercase(Locale.US)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                    ?: "application/octet-stream"
                found += MediaEntry(Uri.fromFile(file), file.name, mime, file.length(),
                    file.lastModified(), file.parentFile?.relativeToOrNull(root)?.path.orEmpty())
            }
        }
        return found
    }

    private var lastProgress = 0L
    private fun scanProgress(phase: String, done: Int, total: Int) {
        val now = SystemClock.elapsedRealtime()
        if (done != total && now - lastProgress < 1000) return
        lastProgress = now
        val percent = if (total == 0) 100 else (done * 100 / total).coerceIn(0, 100)
        setProgressAsync(workDataOf("phase" to phase, "done" to done,
            "total" to total, "percent" to percent))
        setForegroundAsync(foreground("$phase  $done / $total", percent))
    }

    override fun doWork(): Result {
        try {
            setForegroundAsync(foreground("Finding media on this device…", 0)).get()
        } catch (_: Exception) {
            return Result.retry()
        }
        return try {
                val media = mediaEntries()
                val entries = media + if (Environment.isExternalStorageManager())
                    sharedFileEntries(media) else emptyList()
                val existing = dao.allItems()
                val previouslyTrashed = existing.filter { it.cleanupChoice == "trashed" }
                    .mapTo(HashSet()) { it.id }
                val known = existing.associateBy { it.mediaUri ?: it.uri }.toMutableMap()
                val seenIds = HashSet<Long>()
                var listed = 0
                for (batch in entries.chunked(400)) {
                    if (isStopped) return Result.retry()
                    val additions = ArrayList<Pair<String, ItemRow>>()
                    val changes = ArrayList<ItemRow>()
                    val changedContent = ArrayList<ItemRow>()
                    val changedNames = ArrayList<ItemRow>()
                    for (entry in batch) {
                        val key = entry.mediaUri ?: entry.uri.toString()
                        val legacyKey = if (entry.mediaUri != null &&
                            entry.volume == MediaStore.VOLUME_EXTERNAL_PRIMARY)
                            key.replace("/external_primary/", "/external/") else null
                        val old = known[key] ?: legacyKey?.let(known::get)
                        val contentChanged = old != null && (old.size != entry.size ||
                            old.modified != entry.modified || old.mime != entry.mime)
                        val base = old ?: ItemRow(uri = entry.uri.toString(),
                            name = entry.name, mime = entry.mime)
                        val row = base.copy(name = entry.name, mime = entry.mime,
                            size = entry.size, modified = entry.modified,
                            mediaUri = entry.mediaUri,
                            camera = entry.path.trimEnd('/').equals("DCIM/Camera", true),
                            available = true,
                            hash = if (contentChanged) null else base.hash,
                            ocrText = if (contentChanged) "" else base.ocrText,
                            scannedHash = if (contentChanged) null else base.scannedHash,
                            friendMatch = if (contentChanged) false else base.friendMatch,
                            faceReview = if (contentChanged) false else base.faceReview,
                            dateHint = if (contentChanged) null else base.dateHint,
                            visualHash = if (contentChanged) null else base.visualHash,
                            faceStamp = if (contentChanged) null else base.faceStamp,
                            cleanupChoice = if (base.cleanupChoice == "trashed") "keep"
                                else base.cleanupChoice)
                        if (old == null) additions += key to row
                        else {
                            seenIds += old.id
                            known[key] = row
                            if (row != old) changes += row
                            if (contentChanged) changedContent += row
                            else if (row.name != old.name) changedNames += row
                        }
                    }
                    for (row in changes) {
                        dao.updateScanMetadata(row.scanMetadata())
                        if (row.id in previouslyTrashed)
                            dao.markRestored(row.id)
                    }
                    if (additions.isNotEmpty()) {
                        val ids = dao.insertItems(additions.map { it.second })
                        val searchRows = ArrayList<SearchRow>(ids.size)
                        for (index in ids.indices) {
                            val (key, row) = additions[index]
                            known[key] = row.copy(id = ids[index])
                            seenIds += ids[index]
                            searchRows += SearchRow(ids[index], "${row.name} Unsorted")
                        }
                        dao.indexRows(searchRows)
                    }
                    for (row in changedContent) {
                        dao.clearSuggestions(row.id)
                        updateIndex(row)
                    }
                    for (row in changedNames) updateIndex(row)
                    listed += batch.size
                    scanProgress("Listing files", listed, entries.size)

                }


                for (old in existing) {
                    if (old.id !in seenIds && old.cleanupChoice != "trashed") {
                        val available = canRead(Uri.parse(old.uri))
                        if (available != old.available) dao.setAvailable(old.id, available)
                    }
                }

                val extras = existing.filter { it.id !in seenIds && it.available &&
                    it.cleanupChoice != "trashed" }.map {
                    MediaEntry(Uri.parse(it.uri), it.name, it.mime, it.size, it.modified, "",
                        it.mediaUri)
                }
                val pool = entries + extras
                val sizes = pool.map { it.size }.filter { it >= 0 }.groupingBy { it }.eachCount()
                val candidates = pool.filter { (sizes[it.size] ?: 0) > 1 }
                val quickGroups = HashMap<String, MutableList<MediaEntry>>()
                var checked = 0
                for (entry in candidates) {
                    if (isStopped) return Result.retry()
                    val key = entry.mediaUri ?: entry.uri.toString()
                    val item = known[key] ?: continue
                    val quick = runCatching { quickHash(Uri.parse(item.uri)) }.getOrNull()
                    if (quick != null) quickGroups.getOrPut("${entry.size}:$quick") {
                        ArrayList()
                    }.add(entry)
                    else if (!canRead(Uri.parse(item.uri))) dao.setAvailable(item.id, false)
                    checked++
                    if (checked % 40 == 0 || checked == candidates.size)
                        scanProgress("Checking possible copies", checked, candidates.size)
                }
                val fullCandidates = quickGroups.values.filter { it.size > 1 }.flatten()
                val fullKeys = fullCandidates.mapTo(HashSet()) { it.mediaUri ?: it.uri.toString() }
                val hashUpdates = ArrayList<ItemRow>()
                for (entry in pool) {
                    val key = entry.mediaUri ?: entry.uri.toString()
                    val item = known[key] ?: continue
                    if (key !in fullKeys && item.hash != null) {
                        val updated = item.copy(hash = null)
                        known[key] = updated
                        hashUpdates += updated
                    }
                }
                for (row in hashUpdates) dao.setHash(row.id, null)
                var hashed = 0
                for (entry in fullCandidates) {
                    if (isStopped) return Result.retry()
                    val key = entry.mediaUri ?: entry.uri.toString()
                    val item = known[key] ?: continue
                    val stamp = "scan:${entry.size}:${entry.modified}"
                    val digest = if (item.hash != null && item.scannedHash == stamp)
                        item.hash else runCatching { hash(Uri.parse(item.uri)) }.getOrNull()
                    if (digest != item.hash) {
                        val updated = item.copy(hash = digest)
                        known[key] = updated
                        dao.setHash(updated.id, digest)
                    }
                    hashed++
                    if (hashed % 10 == 0 || hashed == fullCandidates.size)
                        scanProgress("Verifying exact copies", hashed, fullCandidates.size)
                }


                val refs = FaceProfiles.references(friends)
                val referenceVersion = FaceProfiles.referenceVersion(friends)
                val people = refs.map(FaceReference::person).distinct()
                val images = entries.filter { it.mime.startsWith("image/") }
                    .sortedWith(compareByDescending<MediaEntry> {
                        it.name.contains("screenshot", true) ||
                            it.name.contains("receipt", true) ||
                            it.name.contains("ticket", true) ||
                            it.path.contains("Screenshots", true) ||
                            it.path.contains("Download", true)
                    }.thenByDescending { it.modified })
                var read = 0
                for (entry in images) {
                    if (isStopped) return Result.retry()
                    val key = entry.mediaUri ?: entry.uri.toString()
                    val old = known[key] ?: continue
                    val stamp = "scan:${entry.size}:${entry.modified}"
                    val faceStamp = "face:${entry.size}:${entry.modified}:$referenceVersion"
                    val ocrNeeded = old.scannedHash != stamp
                    val faceNeeded = refs.isNotEmpty() && old.faceStamp != faceStamp
                    if (ocrNeeded || faceNeeded) {
                        val uri = Uri.parse(old.uri)
                        val result = if (ocrNeeded) runCatching { ocr(uri) } else null
                        if (result?.isFailure == true && !canRead(uri)) dao.setAvailable(old.id, false)
                        val words = result?.getOrNull()?.first ?: old.ocrText
                        val visualHash = result?.getOrNull()?.second ?: old.visualHash
                        val faces = if (faceNeeded)
                            runCatching { engine.features(uri) }.getOrNull() else emptyList()
                        val outcome = if (faceNeeded && faces != null) FaceMatching.resolve(
                            FaceMatching.candidates(faces, refs),
                            FaceProfiles.decisions(friends, old, people)) else null
                        val matched = outcome?.protected ?: old.friendMatch
                        val faceReview = outcome?.review ?: old.faceReview
                        val updated = old.copy(ocrText = words,
                            scannedHash = if (result?.isSuccess == true) stamp else old.scannedHash,
                            friendMatch = matched,
                            faceReview = faceReview,
                            dateHint = Categories.pastDate(words),
                            visualHash = visualHash,
                            faceStamp = if (faceNeeded && faces != null) faceStamp else old.faceStamp)
                        dao.setImageAnalysis(updated.id, words, updated.scannedHash,
                            matched, faceReview, updated.dateHint, visualHash, updated.faceStamp)
                        known[key] = updated
                        val suggestions = Categories.suggested(words).toMutableSet()
                        if (matched) suggestions += "People"
                        dao.clearSuggestions(updated.id)
                        if (suggestions.isNotEmpty())
                            dao.suggest(suggestions.map { SuggestionRow(updated.id, it) })
                        updateIndex(updated)
                    }
                    read++
                    if (read % 8 == 0 || read == images.size)
                        scanProgress("Reading text", read, images.size)

                }
                val missingFingerprints = images.filter { entry ->
                    known[entry.mediaUri ?: entry.uri.toString()]?.visualHash == null
                }
                for ((index, entry) in missingFingerprints.withIndex()) {
                    if (isStopped) return Result.retry()
                    val key = entry.mediaUri ?: entry.uri.toString()
                    val item = known[key] ?: continue
                    val visualHash = VisualSimilarity.fingerprint(applicationContext,
                        Uri.parse(item.uri))
                    if (visualHash != null) {
                        dao.setVisualHash(item.id, visualHash)
                        known[key] = item.copy(visualHash = visualHash)
                    }
                    if (index % 12 == 0 || index + 1 == missingFingerprints.size)
                        scanProgress("Comparing images", index + 1, missingFingerprints.size)
                }
                Result.success(workDataOf("message" to
                    "Scan complete: ${entries.size} files, exact copies checked, text indexed, visual matches suggested"))
        } catch (e: Exception) {
            Result.failure(workDataOf("message" to
                "Scan stopped: ${e.localizedMessage ?: e.javaClass.simpleName}"))
        } finally {
            runCatching { reader.close() }
            runCatching { db.close() }
        }
    }

    private fun canRead(uri: Uri): Boolean = runCatching {
        applicationContext.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    private fun digest(uri: Uri, firstBlockOnly: Boolean): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(applicationContext.contentResolver.openInputStream(uri)).use { stream ->
            val bytes = ByteArray(65536)
            do {
                val n = stream.read(bytes)
                if (n < 0) break
                digest.update(bytes, 0, n)
            } while (!firstBlockOnly)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun hash(uri: Uri) = digest(uri, false)
    private fun quickHash(uri: Uri) = digest(uri, true)

    private fun ocr(uri: Uri): Pair<String, String?> {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(applicationContext.contentResolver, uri)) {
                decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val edge = maxOf(info.size.width, info.size.height)
            if (edge > 1600) decoder.setTargetSize(
                maxOf(1, info.size.width * 1600 / edge),
                maxOf(1, info.size.height * 1600 / edge))
        }
        return try {
            val visualHash = VisualSimilarity.fingerprint(bitmap)
            Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0))).text to visualHash
        }
        finally { bitmap.recycle() }
    }

    private fun updateIndex(item: ItemRow) {
        val labels = dao.suggestions(item.id).mapTo(mutableSetOf()) { it.category }
        for (choice in dao.corrections(item.id)) {
            if (choice.included) labels += choice.category else labels -= choice.category
        }
        dao.clearSearch(item.id)
        dao.index(SearchRow(item.id, listOf(item.name, item.ocrText,
            if (labels.isEmpty()) "Unsorted" else labels.joinToString(" ")).joinToString(" ")))
    }
}
