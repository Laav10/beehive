package dev.beehive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.webkit.MimeTypeMap
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.core.content.FileProvider
import androidx.lifecycle.Observer
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.security.MessageDigest
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private enum class Bin { KEEP, REVIEW, DELETE }
    private enum class Sort { NEWEST, OLDEST, LARGEST, SMALLEST, NAME }
    private data class Card(val item: ItemRow, val labels: Set<String>, val bin: Bin,
                            val reason: String, val retained: ItemRow? = null,
                            val visualPeer: ItemRow? = null)
    private data class MediaEntry(val uri: Uri, val name: String, val mime: String,
                                  val size: Long, val modified: Long, val path: String,
                                  val mediaUri: String? = null, val volume: String = "external_primary")

    private val worker = Executors.newSingleThreadExecutor()
    private val thumbnails = Executors.newFixedThreadPool(2)
    private val thumbnailCache = LruCache<String, Bitmap>(80)
    private val searchHandler = Handler(Looper.getMainLooper())
    private var pendingSearch: Runnable? = null
    private val db by lazy { Library.open(applicationContext) }
    private val dao by lazy { db.dao() }
    private val engine by lazy { FaceEngine(applicationContext) }
    private val reader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val friends by lazy { getSharedPreferences("friends", MODE_PRIVATE) }
    private val ui by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private val scanWork by lazy {
        WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(DeviceScanWorker.NAME)
    }
    private var collectionId = 0L
    private var scopeCollectionId = 0L
    private var collectionName = ""
    private var collectionChoices = emptyList<CollectionRow>()
    private var pendingPersonName = ""
    private var pendingTrash = emptySet<Long>()
    private var pendingTrashQueue = emptyList<Long>()
    private var bin = Bin.KEEP
    private var sort = Sort.NEWEST
    private var dateDays = 0
    private var minimumSize = 0L
    private var format = "All formats"
    @Volatile private var generation = 0
    private var activeTasks = 0
    private var scanActive = false
    private var lastScanRefresh = 0L
    private val scanObserver = Observer<List<WorkInfo>> { infos ->
        val current = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            ?: infos.lastOrNull()
        scanActive = current?.state == WorkInfo.State.RUNNING ||
            current?.state == WorkInfo.State.ENQUEUED
        scanButton.text = if (scanActive) "SCANNING" else "SCAN DEVICE"
        progress.visibility = if (scanActive) View.VISIBLE else View.GONE
        progressLabel.visibility = if (scanActive) View.VISIBLE else View.GONE
        when (current?.state) {
            WorkInfo.State.RUNNING -> {
                val phase = current.progress.getString("phase") ?: "Finding media on this device"
                val done = current.progress.getInt("done", 0)
                val total = current.progress.getInt("total", 0)
                progress.progress = current.progress.getInt("percent", 0)
                progressLabel.text = if (total > 0) "$phase  $done / $total" else "$phase…"
                val now = SystemClock.elapsedRealtime()
                if (now - lastScanRefresh > 10000) {
                    lastScanRefresh = now
                    refresh()
                }
            }
            WorkInfo.State.ENQUEUED -> progressLabel.text = "Waiting to continue in background…"
            WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED -> {
                current.outputData.getString("message")?.let(::showStatus)
                refresh()
            }
            else -> Unit
        }
        if (infos.isEmpty() && hasSomeMediaAccess() &&
            !ui.getBoolean("everScanScheduled", false)) startScan()
    }
    private val selectedIds = mutableSetOf<Long>()
    private val animatedIds = mutableSetOf<Long>()
    private var displayed = emptyList<Card>()
    private lateinit var heading: TextView
    private lateinit var subheading: TextView
    private lateinit var scopeButton: TextView
    private lateinit var scanButton: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var progressLabel: TextView
    private lateinit var search: EditText
    private lateinit var sortButton: TextView
    private lateinit var filterButton: TextView
    private lateinit var tabs: LinearLayout
    private lateinit var deleteBar: LinearLayout
    private lateinit var selectedLabel: TextView
    private lateinit var selectAllButton: TextView
    private lateinit var deleteButton: TextView
    private lateinit var empty: TextView
    private lateinit var list: RecyclerView
    private val adapter = MediaAdapter()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = "BeeHive"
        collectionId = ui.getLong("collection", 0L)
        window.statusBarColor = BeeHiveStyle.BACKGROUND
        window.navigationBarColor = BeeHiveStyle.BACKGROUND

        val canvas = FrameLayout(this).apply { background = GridBackground(this@MainActivity) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(8), dp(17), dp(8))
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(17), bars.top + dp(8), dp(17), bars.bottom + dp(8))
                insets
            }
        }
        canvas.addView(root, FrameLayout.LayoutParams(-1, -1))
        setContentView(canvas)

        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            root.addView(this, LinearLayout.LayoutParams(-1, dp(42)))
        }
        toolbar.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_bee_mark_dark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(2), dp(2), dp(2), dp(2))
            contentDescription = "BeeHive"
            background = BeeHiveStyle.shape(this@MainActivity, BeeHiveStyle.YELLOW, 12)
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        toolbar.addView(text("BEEHIVE", 14f, BeeHiveStyle.TEXT, true).apply {
            letterSpacing = 0.11f
            setPadding(dp(11), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        action("MENU", toolbar, false, 34) { showMenu(toolbar.getChildAt(2)) }
        space(root, 12)

        heading = text("On this device", 25f, BeeHiveStyle.TEXT, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            root.addView(this)
        }
        subheading = text("Your files stay where they are", 11f, BeeHiveStyle.MUTED).apply {
            setPadding(0, dp(5), 0, 0)
            root.addView(this)
        }
        space(root, 10)
        val sourceActions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            root.addView(this)
        }
        scopeButton = action("ON THIS DEVICE", sourceActions, false, 40, 1f) { showScopeMenu(scopeButton) }
        spaceHorizontal(sourceActions, 8)
        scanButton = action("SCAN DEVICE", sourceActions, true, 40) { scanDevice() }
        progressLabel = text("", 11f, BeeHiveStyle.YELLOW).apply {
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(4))
            root.addView(this)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            max = 100
            progressTintList = ColorStateList.valueOf(BeeHiveStyle.YELLOW)
            progressBackgroundTintList = ColorStateList.valueOf(BeeHiveStyle.BORDER)
            root.addView(this, LinearLayout.LayoutParams(-1, dp(3)))
        }
        status = text("", 11f, BeeHiveStyle.MUTED).apply {
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
            root.addView(this)
        }
        space(root, 10)

        val searchShell = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            background = BeeHiveStyle.shape(this@MainActivity, BeeHiveStyle.SURFACE, 14, BeeHiveStyle.BORDER)
            root.addView(this, LinearLayout.LayoutParams(-1, dp(45)))
        }
        searchShell.addView(ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_search)
            imageTintList = ColorStateList.valueOf(BeeHiveStyle.YELLOW)
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        search = EditText(this).apply {
            hint = "Search files, labels or recognised text"
            setSingleLine()
            textSize = 14f
            setTextColor(BeeHiveStyle.TEXT)
            setHintTextColor(BeeHiveStyle.MUTED)
            setPadding(dp(10), 0, 0, 0)
            background = null
            searchShell.addView(this, LinearLayout.LayoutParams(0, -1, 1f))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    pendingSearch?.let(searchHandler::removeCallbacks)
                    pendingSearch = Runnable { refresh() }.also { searchHandler.postDelayed(it, 130) }
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        space(root, 10)
        tabs = LinearLayout(this).apply {
            background = BeeHiveStyle.shape(this@MainActivity, BeeHiveStyle.SURFACE, 13, BeeHiveStyle.BORDER)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            root.addView(this)
        }
        for (value in Bin.entries) {
            val tab = text(value.name, 11f, BeeHiveStyle.MUTED, true).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.04f
                setOnClickListener {
                    if (bin != value) {
                        bin = value
                        selectedIds.clear()
                        updateTabs(emptyMap())
                        refresh()
                    }
                }
            }
            tabs.addView(tab, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        space(root, 8)
        val toolsRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            root.addView(this)
        }
        sortButton = action("NEWEST FIRST", toolsRow, false, 34, 1f) { showSortMenu(sortButton) }
        spaceHorizontal(toolsRow, 7)
        filterButton = action("FILTER", toolsRow, false, 34, 1f) { showFilterMenu(filterButton) }
        space(root, 6)
        deleteBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            root.addView(this)
        }
        selectedLabel = text("0 selected", 12f, BeeHiveStyle.MUTED, true)
        deleteBar.addView(selectedLabel, LinearLayout.LayoutParams(0, -2, 1f))
        selectAllButton = action("SELECT ALL", deleteBar, false, 34) { toggleSelectAll() }
        spaceHorizontal(deleteBar, 7)
        deleteButton = action("TRASH SELECTED", deleteBar, true, 34) {
            if (selectedIds.isEmpty()) showStatus("Select files to move to the recycle bin")
            else requestTrash(selectedIds.toSet())
        }
        space(root, 5)
        val body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            clipToPadding = false
            setPadding(0, 0, 0, dp(20))
        }
        body.addView(list, FrameLayout.LayoutParams(-1, -1))
        empty = text("", 14f, BeeHiveStyle.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(25), dp(25), dp(25), dp(25))
            visibility = View.GONE
        }
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        updateTabs(emptyMap())
        refresh()
        val wasPaused = ui.getBoolean("scanPaused", false)
        if (wasPaused)
            ui.edit().remove("scanPaused").remove("everScanScheduled").apply()
        if (wasPaused && hasSomeMediaAccess()) startScan(true)
        scanWork.observeForever(scanObserver)
    }

    private fun dp(value: Number) = BeeHiveStyle.dp(this, value)
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }
    private fun space(parent: LinearLayout, height: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }
    private fun spaceHorizontal(parent: LinearLayout, width: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(dp(width), 1))
    }
    private fun action(label: String, parent: LinearLayout, filled: Boolean, height: Int,
                       weight: Float = 0f, click: () -> Unit): TextView {
        val view = text(label, 11f, if (filled) BeeHiveStyle.BACKGROUND else BeeHiveStyle.YELLOW, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            setPadding(dp(14), 0, dp(14), 0)
            background = BeeHiveStyle.ripple(this@MainActivity,
                if (filled) BeeHiveStyle.YELLOW else BeeHiveStyle.SURFACE, 11,
                if (filled) null else BeeHiveStyle.BORDER)
            setOnClickListener { if (activeTasks == 0) click() }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    0 -> v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
                    1, 3 -> v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                }
                false
            }
        }
        val width = if (weight > 0f) 0 else if (parent.orientation == LinearLayout.HORIZONTAL) -2 else -1
        parent.addView(view, LinearLayout.LayoutParams(width, dp(height), weight))
        return view
    }
    private fun showStatus(message: String) {
        status.text = message
        status.visibility = View.VISIBLE
    }
    private fun showDialog(dialog: AlertDialog) {
        dialog.show()
        dialog.window?.let { window ->
            window.setBackgroundDrawable(BeeHiveStyle.shape(this, BeeHiveStyle.SURFACE, 18, BeeHiveStyle.BORDER))
            window.attributes = window.attributes.apply { windowAnimations = R.style.BeeHiveDialogMotion }
        }
        for (button in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL))
            dialog.getButton(button)?.setTextColor(BeeHiveStyle.YELLOW)
    }
    private fun work(message: String, task: () -> Unit) {
        activeTasks++
        showStatus(message)
        worker.execute {
            try { task() } catch (e: Exception) {
                runOnUiThread { showStatus("Could not finish: ${e.localizedMessage ?: e.javaClass.simpleName}") }
            } finally {
                runOnUiThread { activeTasks = (activeTasks - 1).coerceAtLeast(0) }
            }
        }
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "On this device")
            menu.add(0, 2, 1, "Collections")
            menu.add(0, 3, 2, "New collection")
            menu.add(0, 4, 3, "Rename current collection")
            menu.add(0, 5, 4, "Add files to collection")
            menu.add(0, 6, 5, "Add person")
            menu.add(0, 7, 6, "Organise current collection")
            menu.add(0, 8, 7, "Include downloads and documents")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> { scopeCollectionId = 0; selectedIds.clear(); search.setText(""); refresh() }
                    2 -> chooseCollection()
                    3 -> createCollection()
                    4 -> renameCollection()
                    5 -> if (needCollection()) pick(2)
                    6 -> nameReference()
                    7 -> if (needCollection()) organiseCollection()
                    8 -> requestAllFilesAccess()
                }
                true
            }
            show()
        }
    }

    private fun showScopeMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 0, 0, "On this device")
            val choices = mutableMapOf<Int, Long>()
            collectionChoices.forEachIndexed { index, row ->
                menu.add(0, index + 1, index + 1, row.name)
                choices[index + 1] = row.id
            }
            menu.add(0, -1, 1000, "New collection")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    0 -> { scopeCollectionId = 0; selectedIds.clear(); search.setText(""); refresh() }
                    -1 -> createCollection()
                    else -> choices[it.itemId]?.let { id ->
                        collectionId = id
                        scopeCollectionId = id
                        ui.edit().putLong("collection", id).apply()
                        selectedIds.clear()
                        search.setText("")
                        refresh()
                    }
                }
                true
            }
            show()
        }
    }

    private fun chooseCollection() {
        worker.execute {
            val rows = dao.collections()
            runOnUiThread {
                val choices = rows.map { it.name }.plus("Create collection")
                var createRequested = false
                val dialog = AlertDialog.Builder(this).setTitle("Collections")
                    .setItems(choices.toTypedArray()) { _, which ->
                        if (which == rows.size) createRequested = true else {
                            collectionId = rows[which].id
                            scopeCollectionId = collectionId
                            ui.edit().putLong("collection", collectionId).apply()
                            selectedIds.clear()
                            search.setText("")
                            refresh()
                        }
                    }.create()
                dialog.setOnDismissListener { if (createRequested) createCollection() }
                showDialog(dialog)
            }
        }
    }

    private fun createCollection() {
        editName("New collection", "") { name ->
            work("Creating collection…") {
                val id = dao.insertCollection(CollectionRow(name = name))
                runOnUiThread {
                    collectionId = id
                    scopeCollectionId = id
                    ui.edit().putLong("collection", id).apply()
                    search.setText("")
                    showStatus("Collection created")
                    refresh()
                }
            }
        }
    }

    private fun needCollection(): Boolean {
        if (collectionId != 0L) return true
        showStatus("Create a collection first")
        createCollection()
        return false
    }

    private fun editName(title: String, old: String, done: (String) -> Unit) {
        val entry = EditText(this).apply { setText(old); selectAll(); setSingleLine() }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(entry)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val name = entry.text.toString().trim()
                if (name.isNotEmpty()) done(name) else showStatus("Enter a name")
            }.create()
        dialog.setOnShowListener { entry.requestFocus(); entry.selectAll() }
        showDialog(dialog)
    }

    private fun renameCollection() {
        if (!needCollection()) return
        work("Opening collection…") {
            val row = dao.collections().firstOrNull { it.id == collectionId } ?: return@work
            runOnUiThread {
                editName("Rename collection", row.name) { name ->
                    work("Renaming…") {
                        dao.updateCollection(row.copy(name = name))
                        runOnUiThread { showStatus("Collection renamed"); refresh() }
                    }
                }
            }
        }
    }

    private fun nameReference() {
        editName("Person's name", "") { name -> pendingPersonName = name; pick(1) }
    }

    private fun pick(code: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (code == 1) "image/*" else "*/*"
            if (code == 2) putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("image/*", "video/*", "application/pdf"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, code == 2)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, code)
    }

    private fun hasFullMediaAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun hasSomeMediaAccess(): Boolean =
        hasFullMediaAccess() || if (Build.VERSION.SDK_INT >= 34)
            checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else if (Build.VERSION.SDK_INT >= 33)
            checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else false

    private fun scanDevice() {
        if (scanActive) {
            showStatus("Scanning continues in the background, even when you leave the app")
            return
        }
        if (!hasFullMediaAccess()) {
            val permissions = when {
                Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO)
                else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            requestPermissions(permissions, 10)
        } else startScan(true)
    }

    private fun requestAllFilesAccess() {
        if (Environment.isExternalStorageManager()) {
            scanDevice()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Scan shared storage")
            .setMessage("Android needs one-time All files access to include Downloads and documents. BeeHive reads files in place and does not copy them. Files without Android Trash support stay in Review.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open settings") { _, _ ->
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName"))
                runCatching { startActivityForResult(intent, 4) }.onFailure {
                    startActivityForResult(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), 4)
                }
            }.create()
        showDialog(dialog)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (hasSomeMediaAccess()) startScan()
            else showStatus("Allow photo and video access to scan this device")
        }
    }

    private fun startScan(replace: Boolean = false) {
        if (!hasSomeMediaAccess()) return
        DeviceScanWorker.enqueue(this, replace)
        ui.edit().putBoolean("everScanScheduled", true).apply()
        progress.visibility = View.VISIBLE
        progressLabel.visibility = View.VISIBLE
        progressLabel.text = "Scan scheduled; it continues in the background"
    }

    @Deprecated("Platform activity result")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == 4) {
            if (Environment.isExternalStorageManager()) scanDevice()
            else showStatus("All files access was not enabled; gallery scanning is still available")
            return
        }
        if (code == 3) {
            val ids = pendingTrash
            pendingTrash = emptySet()
            if (result == RESULT_OK) work("Updating library…") {
                for (item in dao.allItems().filter { it.id in ids }) {
                    dao.markTrashed(item.id)
                }
                runOnUiThread {
                    selectedIds.removeAll(ids)
                    showStatus("${ids.size} file(s) moved to Android Trash")
                    refresh()
                    if (pendingTrashQueue.isNotEmpty()) {
                        val next = pendingTrashQueue.toSet()
                        pendingTrashQueue = emptyList()
                        requestTrash(next)
                    }
                }
            } else {
                pendingTrashQueue = emptyList()
                showStatus("Recycle-bin request cancelled")
            }
            return
        }
        if (result != RESULT_OK || data == null) return
        val clips = data.clipData
        val uris = (if (clips != null) (0 until clips.itemCount).map { clips.getItemAt(it).uri }
            else listOfNotNull(data.data)).distinct()
        if (uris.isEmpty()) return
        for (uri in uris) runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (code == 1) {
            val name = pendingPersonName
            work("Reading reference…") {
                val faces = engine.features(uris.first())
                require(faces.size == 1) { "Choose one clearly visible face." }
                FaceProfiles.addManual(friends, name, faces.single())
                dao.invalidateFaceScans()
                runOnUiThread {
                    showStatus("Reference saved for $name; matching will update on scan")
                    if (hasSomeMediaAccess()) startScan(true)
                }
            }
        } else if (code == 2) {
            val target = collectionId
            work("Adding files to collection…") {
                for (uri in uris) {
                    val existing = dao.item(uri.toString())
                    val id = existing?.id ?: dao.insertItem(inspect(uri))
                    dao.add(MembershipRow(target, id))
                    if (existing == null) dao.item(uri.toString())?.let(::updateIndex)
                }
                runOnUiThread {
                    scopeCollectionId = target
                    showStatus("${uris.size} file(s) added without copying")
                    refresh()
                    organiseCollection()
                }
            }
        }
    }

    private fun field(uri: Uri, key: String): String? = runCatching {
        contentResolver.query(uri, arrayOf(key), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun inspect(uri: Uri): ItemRow {
        val media = runCatching { MediaStore.getMediaUri(this, uri) }.getOrNull()
        val path = media?.let { field(it, MediaStore.MediaColumns.RELATIVE_PATH) }
        val name = field(uri, OpenableColumns.DISPLAY_NAME) ?: "Selected file"
        val providedMime = contentResolver.getType(uri)
        val guessedMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
            name.substringAfterLast('.', "").lowercase(Locale.ROOT))
        return ItemRow(uri = uri.toString(),
            name = name,
            mime = if (providedMime.isNullOrBlank() || providedMime == "application/octet-stream")
                guessedMime ?: providedMime ?: "application/octet-stream" else providedMime,
            size = field(uri, OpenableColumns.SIZE)?.toLongOrNull() ?: -1,
            modified = field(uri, "last_modified")?.toLongOrNull() ?: -1,
            mediaUri = media?.toString(),
            camera = path?.trimEnd('/')?.equals("DCIM/Camera", true) == true,
            available = canRead(uri))
    }

    private fun canRead(uri: Uri): Boolean = runCatching {
        contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    private fun hash(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
            val bytes = ByteArray(65536)
            while (true) {
                val n = stream.read(bytes)
                if (n < 0) break
                digest.update(bytes, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun quickHash(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
            val bytes = ByteArray(65536)
            val n = stream.read(bytes)
            if (n > 0) digest.update(bytes, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun ocr(uri: Uri): Pair<String, String?> {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) {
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

    private fun organiseCollection() {
        val target = collectionId
        work("Organising collection…") {
            var scanned = 0
            val refs = FaceProfiles.references(friends)
            val referenceVersion = FaceProfiles.referenceVersion(friends)
            val people = refs.map(FaceReference::person).distinct()
            for (old in dao.items(target)) {
                val uri = Uri.parse(old.uri)
                if (!canRead(uri)) {
                    dao.setAvailable(old.id, false)
                    continue
                }
                val current = inspect(uri)
                val digest = runCatching { hash(uri) }.getOrNull()
                if (digest == null) {
                    dao.setAvailable(old.id, false)
                    continue
                }
                val pdf = current.mime == "application/pdf"
                val stamp = if (current.size >= 0 && current.modified >= 0)
                    "${if (pdf) "pdf-ocr-v1" else "scan"}:${current.size}:${current.modified}"
                    else if (pdf) "pdf-ocr-v1:$digest" else digest
                val changed = old.scannedHash != stamp ||
                    (old.hash != null && old.hash != digest)
                val contentChanged = old.size != current.size || old.modified != current.modified ||
                    (old.hash != null && old.hash != digest)
                val image = current.mime.startsWith("image/")
                val faceStamp = "face:${current.size}:${current.modified}:$referenceVersion"
                val faceNeeded = image && refs.isNotEmpty() &&
                    (contentChanged || old.faceStamp != faceStamp)
                val ocrResult = if (image && changed) runCatching { ocr(uri) } else null
                val pdfResult = if (pdf && changed) runCatching { PdfText.read(this, uri, reader) }
                    else null
                val words = ocrResult?.getOrNull()?.first ?: pdfResult?.getOrNull()
                    ?: if (changed) "" else old.ocrText
                val visualHash = if (image) ocrResult?.getOrNull()?.second
                    ?: if (changed || old.visualHash == null)
                        VisualSimilarity.fingerprint(this, uri) else old.visualHash
                    else null
                val faces = if (faceNeeded)
                    runCatching { engine.features(uri) }.getOrNull()
                    else emptyList()
                val decisions = FaceProfiles.decisions(friends, old, people)
                val outcome = if (faceNeeded && faces != null) FaceMatching.resolve(
                    FaceMatching.candidates(faces, refs), decisions) else null
                val matched = outcome?.protected ?: if (contentChanged) false else old.friendMatch
                val faceReview = outcome?.review ?: if (contentChanged) false else old.faceReview
                val suggestions = Categories.suggested(words).toMutableSet()
                if (matched) suggestions += "People"
                val row = old.copy(name = current.name, mime = current.mime, size = current.size,
                    modified = current.modified, mediaUri = current.mediaUri ?: old.mediaUri,
                    camera = current.camera || old.camera, available = true, hash = digest,
                    ocrText = words, scannedHash = if (ocrResult?.isFailure == true ||
                        pdfResult?.isFailure == true) null else stamp,
                    friendMatch = matched,
                    faceReview = faceReview,
                    dateHint = Categories.pastDate(words), visualHash = visualHash,
                    faceStamp = if (faceNeeded && faces != null) faceStamp else old.faceStamp)
                dao.updateScanMetadata(row.scanMetadata())
                dao.clearSuggestions(row.id)
                if (suggestions.isNotEmpty()) dao.suggest(suggestions.map { SuggestionRow(row.id, it) })
                updateIndex(row)
                scanned++
            }
            runOnUiThread { showStatus("$scanned file(s) organised"); refresh() }
        }
    }

    private fun labels(itemId: Long): Set<String> {
        val found = dao.suggestions(itemId).mapTo(mutableSetOf()) { it.category }
        for (choice in dao.corrections(itemId)) {
            if (choice.included) found += choice.category else found -= choice.category
        }
        return found
    }

    private fun updateIndex(item: ItemRow) {
        val categories = labels(item.id)
        val content = listOf(item.name, item.ocrText,
            if (categories.isEmpty()) "Unsorted" else categories.joinToString(" ")).joinToString(" ")
        dao.clearSearch(item.id)
        dao.index(SearchRow(item.id, content))
    }

    private fun makeCards(items: List<ItemRow>): List<Card> {
        val visible = items.filter { it.cleanupChoice != "trashed" }
        val suggestions = dao.allSuggestions().groupBy { it.itemId }
        val corrections = dao.allCorrections().groupBy { it.itemId }
        val exactGroups = visible.filter { it.available && it.hash != null }.groupBy { it.hash }
        val visualPeers = VisualSimilarity.reviewPeers(visible.filter { it.available }.mapNotNull { item ->
            item.visualHash?.let { VisualCandidate(item.id, it, item.hash) }
        })
        val byId = visible.associateBy { it.id }
        val keepers = exactGroups.mapValues { (_, group) ->
                group.minWithOrNull(compareBy<ItemRow> { it.cleanupChoice != "keep" }
                    .thenBy { it.cleanupChoice == "queue" }
                    .thenBy { !it.camera }.thenBy { !it.friendMatch }.thenBy { it.id })
            }
        return visible.map { item ->
            val keeper = keepers[item.hash]?.takeIf { it.id != item.id }
            val visualPeer = visualPeers[item.id]?.let(byId::get)
            val labels = suggestions[item.id].orEmpty().mapTo(mutableSetOf()) { it.category }
            for (choice in corrections[item.id].orEmpty()) {
                if (choice.included) labels += choice.category else labels -= choice.category
            }
            val (kind, reason) = when {
                !item.available -> Bin.REVIEW to "File unavailable; reconnect or grant access"
                item.cleanupChoice == "keep" -> Bin.KEEP to "Kept by you"
                item.cleanupChoice == "queue" && keepers[item.hash]?.id == item.id &&
                    (exactGroups[item.hash]?.size ?: 0) > 1 ->
                    Bin.KEEP to "One exact original retained"
                item.cleanupChoice == "queue" -> Bin.DELETE to "Moved here by you"
                item.cleanupChoice == "review" -> Bin.REVIEW to "Moved here by you"
                item.camera -> Bin.KEEP to "Camera original protected"
                item.friendMatch -> Bin.KEEP to "Recognised person protected"
                keeper != null && item.mediaUri != null -> Bin.DELETE to "Exact extra copy of ${keeper.name}"
                keeper != null -> Bin.REVIEW to "Exact extra copy; Android Trash is unavailable for this file"
                item.dateHint != null -> Bin.REVIEW to "${item.dateHint}; review suggestion"
                item.faceReview -> Bin.REVIEW to "Person match uncertain"
                visualPeer != null -> Bin.REVIEW to
                    "Visually similar to ${visualPeer.name}; compare manually"
                item.name.contains("screenshot", true) || item.uri.contains("Screenshots", true) ->
                    Bin.REVIEW to "Screenshot for review"
                else -> Bin.KEEP to "No cleanup needed"
            }
            Card(item, labels, kind, reason, keeper, visualPeer)
        }
    }

    private fun refresh() {
        if (isDestroyed || !::list.isInitialized || !::search.isInitialized) return
        val token = ++generation
        val scope = scopeCollectionId
        val query = search.text.toString()
        val selectedBin = bin
        val selectedSort = sort
        val window = dateDays
        val size = minimumSize
        val type = format
        worker.execute {
            if (token != generation) return@execute
            val all = makeCards(dao.allItems())
            if (token != generation) return@execute
            val collections = dao.collections()
            val collection = if (scope == 0L) null else collections.firstOrNull { it.id == scope }
            val memberIds = if (scope == 0L) null else dao.membershipIds(scope).toSet()
            val scoped = all.filter { memberIds == null || it.item.id in memberIds }
            val indexed = if (query.isBlank()) null else if (query.trim().equals("Unsorted", true)) {
                all.filter { it.labels.isEmpty() }.mapTo(HashSet()) { it.item.id }
            } else {
                val terms = Regex("[\\p{L}\\p{N}]+").findAll(query).map { it.value }.toList()
                if (terms.isEmpty()) emptySet() else runCatching {
                    dao.search(terms.joinToString(" ") { "\"$it\"*" }).toSet()
                }.getOrDefault(emptySet())
            }
            val now = System.currentTimeMillis()
            val filtered = scoped.filter { card ->
                (card.bin == selectedBin || (scope != 0L && query.isNotBlank())) &&
                    (indexed == null || card.item.id in indexed) &&
                    (window == 0 || (card.item.modified > 0 &&
                        card.item.modified >= now - window * 86400000L)) &&
                    card.item.size >= size && matchesFormat(card.item.mime, type)
            }
            val comparator = when (selectedSort) {
                Sort.NEWEST -> compareByDescending<Card> { it.item.modified }.thenBy { it.item.name.lowercase() }
                Sort.OLDEST -> compareBy<Card> {
                    if (it.item.modified < 0) Long.MAX_VALUE else it.item.modified
                }.thenBy { it.item.name.lowercase() }
                Sort.LARGEST -> compareByDescending<Card> { it.item.size }.thenBy { it.item.name.lowercase() }
                Sort.SMALLEST -> compareBy<Card> {
                    if (it.item.size < 0) Long.MAX_VALUE else it.item.size
                }.thenBy { it.item.name.lowercase() }
                Sort.NAME -> compareBy<Card> { it.item.name.lowercase() }
            }
            val shown = filtered.sortedWith(comparator)
            val counts = Bin.entries.associateWith { value -> scoped.count { it.bin == value } }
            runOnUiThread {
                if (token != generation || scope != scopeCollectionId) return@runOnUiThread
                collectionChoices = collections
                collectionName = collection?.name ?: ""
                heading.text = collection?.name ?: "On this device"
                subheading.text = if (scope == 0L)
                    "${scoped.size} files · ${accessLabel()} · Originals stay in place"
                else "${scoped.size} files · Virtual collection"
                scopeButton.text = if (scope == 0L) "ON THIS DEVICE" else "COLLECTION"
                updateTabs(counts)
                displayed = shown
                selectedIds.retainAll(shown.map { it.item.id }.toSet())
                adapter.submitList(shown)
                empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
                empty.text = when {
                    query.isNotBlank() -> "No matching files"
                    scope == 0L && scoped.isEmpty() -> "Scan this device to find your real photos and videos"
                    selectedBin == Bin.DELETE -> "No files queued for the recycle bin"
                    selectedBin == Bin.REVIEW -> "Nothing needs review"
                    else -> "No files in this view"
                }
                updateDeleteBar()
            }
        }
    }

    private fun accessLabel(): String = when {
        Environment.isExternalStorageManager() -> "Shared storage and SD card"
        hasFullMediaAccess() -> "Full gallery"
        hasSomeMediaAccess() -> "Selected media only"
        else -> "Scan needed"
    }

    private fun matchesFormat(mime: String, choice: String): Boolean = when (choice) {
        "JPEG" -> mime == "image/jpeg"
        "PNG" -> mime == "image/png"
        "HEIC" -> mime == "image/heic" || mime == "image/heif"
        "Video" -> mime.startsWith("video/")
        "PDF" -> mime == "application/pdf"
        "Other" -> mime !in setOf("image/jpeg", "image/png", "image/heic", "image/heif",
            "application/pdf") && !mime.startsWith("video/")
        else -> true
    }

    private fun updateTabs(counts: Map<Bin, Int>) {
        for ((index, value) in Bin.entries.withIndex()) {
            val tab = tabs.getChildAt(index) as TextView
            val selected = value == bin
            tab.text = "${value.name}  ${counts[value] ?: 0}"
            tab.background = BeeHiveStyle.shape(this,
                if (selected) BeeHiveStyle.YELLOW else BeeHiveStyle.SURFACE, 10)
            tab.setTextColor(if (selected) BeeHiveStyle.BACKGROUND else BeeHiveStyle.MUTED)
        }
    }

    private fun showSortMenu(anchor: View) {
        val options = listOf("Newest first", "Oldest first", "Largest first", "Smallest first", "Name")
        PopupMenu(this, anchor).apply {
            options.forEachIndexed { index, label -> menu.add(0, index, index, label) }
            setOnMenuItemClickListener {
                sort = Sort.entries[it.itemId]
                sortButton.text = options[it.itemId].uppercase(Locale.getDefault())
                list.scrollToPosition(0)
                refresh()
                true
            }
            show()
        }
    }

    private fun showFilterMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Date")
            menu.add(0, 2, 1, "Size")
            menu.add(0, 3, 2, "File format")
            menu.add(0, 4, 3, "Clear filters")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> chooseFilter("Date", listOf("Any date", "Past 7 days", "Past 30 days",
                        "Past year"), listOf(0, 7, 30, 365).indexOf(dateDays)) { index ->
                        dateDays = listOf(0, 7, 30, 365)[index]
                    }
                    2 -> chooseFilter("Size", listOf("Any size", "Over 1 MB", "Over 10 MB",
                        "Over 100 MB"), listOf(0L, 1_000_000L, 10_000_000L,
                        100_000_000L).indexOf(minimumSize)) { index ->
                        minimumSize = listOf(0L, 1_000_000L, 10_000_000L, 100_000_000L)[index]
                    }
                    3 -> {
                        val choices = listOf("All formats", "JPEG", "PNG", "HEIC", "Video", "PDF", "Other")
                        chooseFilter("File format", choices, choices.indexOf(format)) { index ->
                            format = choices[index]
                        }
                    }
                    4 -> { dateDays = 0; minimumSize = 0; format = "All formats"; updateFilterLabel(); refresh() }
                }
                true
            }
            show()
        }
    }

    private fun chooseFilter(title: String, choices: List<String>, checked: Int,
                             selected: (Int) -> Unit) {
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(choices.toTypedArray(), checked) { d, which ->
                selected(which)
                updateFilterLabel()
                selectedIds.clear()
                list.scrollToPosition(0)
                refresh()
                d.dismiss()
            }.setNegativeButton("Cancel", null).create()
        showDialog(dialog)
    }

    private fun updateFilterLabel() {
        val count = listOf(dateDays != 0, minimumSize != 0L, format != "All formats").count { it }
        filterButton.text = if (count == 0) "FILTER" else "FILTER  $count"
    }

    private fun updateDeleteBar() {
        deleteBar.visibility = if (bin == Bin.DELETE) View.VISIBLE else View.GONE
        if (bin != Bin.DELETE) return
        val eligible = displayed.count { it.bin == Bin.DELETE && it.item.mediaUri != null && it.item.available }
        selectedLabel.text = "${selectedIds.size} selected"
        selectAllButton.text = if (eligible > 0 && selectedIds.size == eligible) "CLEAR" else "SELECT ALL"
        deleteButton.alpha = if (selectedIds.isEmpty()) 0.48f else 1f
    }

    private fun toggleSelectAll() {
        val eligible = displayed.filter { it.bin == Bin.DELETE && it.item.mediaUri != null && it.item.available }
            .map { it.item.id }.toSet()
        if (eligible.isNotEmpty() && selectedIds.containsAll(eligible)) selectedIds.clear()
        else { selectedIds.clear(); selectedIds.addAll(eligible) }
        adapter.notifyDataSetChanged()
        updateDeleteBar()
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes < 0 -> "Unknown size"
        bytes < 1000 -> "$bytes B"
        bytes < 1_000_000 -> String.format(Locale.US, "%.1f KB", bytes / 1000.0)
        bytes < 1_000_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        else -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    }

    private fun dateLabel(millis: Long): String =
        if (millis <= 0) "Unknown date" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))

    private fun formatLabel(mime: String): String = when {
        mime == "image/jpeg" -> "JPEG"
        mime == "image/png" -> "PNG"
        mime == "image/heic" || mime == "image/heif" -> "HEIC"
        mime == "application/pdf" -> "PDF"
        mime.startsWith("video/") -> "VIDEO"
        else -> mime.substringAfterLast('/').uppercase(Locale.US)
    }

    private inner class MediaHolder(row: LinearLayout, val thumb: FrameLayout,
                                    val photo: ImageView, val placeholder: TextView,
                                    val title: TextView, val meta: TextView, val label: TextView,
                                    val checkbox: CheckBox, val more: TextView) :
        RecyclerView.ViewHolder(row)

    private inner class MediaAdapter : RecyclerView.Adapter<MediaHolder>() {
        private var cards = emptyList<Card>()
        init { setHasStableIds(true) }
        fun submitList(items: List<Card>) {
            cards = items
            notifyDataSetChanged()
        }
        override fun getItemCount() = cards.size
        override fun getItemId(position: Int) = cards[position].item.id
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaHolder {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), dp(7), dp(8), dp(7))
                background = BeeHiveStyle.ripple(this@MainActivity,
                    BeeHiveStyle.SURFACE, 3)
                layoutParams = RecyclerView.LayoutParams(-1, dp(76)).apply { bottomMargin = dp(1) }
            }
            val thumb = FrameLayout(this@MainActivity).apply {
                clipToOutline = true
                background = BeeHiveStyle.shape(this@MainActivity, BeeHiveStyle.SURFACE_HIGH, 10)
            }
            row.addView(thumb, LinearLayout.LayoutParams(dp(50), dp(50)))
            val placeholder = text("FILE", 10f, BeeHiveStyle.YELLOW, true).apply { gravity = Gravity.CENTER }
            thumb.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
            val photo = ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                visibility = View.GONE
            }
            thumb.addView(photo, FrameLayout.LayoutParams(-1, -1))
            val description = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(5), 0)
            }
            row.addView(description, LinearLayout.LayoutParams(0, -2, 1f))
            val title = text("", 14f, BeeHiveStyle.TEXT, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            val meta = text("", 11f, BeeHiveStyle.MUTED).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(5), 0, 0)
            }
            val label = text("", 10f, BeeHiveStyle.YELLOW).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }
            description.addView(title)
            description.addView(meta)
            description.addView(label)
            val checkbox = CheckBox(this@MainActivity).apply {
                buttonTintList = ColorStateList.valueOf(BeeHiveStyle.YELLOW)
                visibility = View.GONE
            }
            row.addView(checkbox, LinearLayout.LayoutParams(dp(44), dp(52)))
            val more = text("⋮", 22f, BeeHiveStyle.MUTED, true).apply {
                gravity = Gravity.CENTER
                contentDescription = "More options"
            }
            row.addView(more, LinearLayout.LayoutParams(dp(34), dp(48)))
            return MediaHolder(row, thumb, photo, placeholder, title, meta, label, checkbox, more)
        }

        override fun onBindViewHolder(holder: MediaHolder, position: Int) {
            val card = cards[position]
            val item = card.item
            holder.itemView.animate().cancel()
            holder.itemView.alpha = 1f
            holder.itemView.translationY = 0f
            holder.title.text = item.name
            holder.meta.text = "${dateLabel(item.modified)}  ·  ${sizeLabel(item.size)}  ·  ${formatLabel(item.mime)}"
            val state = if (scopeCollectionId != 0L && search.text.isNotBlank())
                "${card.bin.name} · " else ""
            holder.label.text = state + if (!item.available) "Unavailable"
                else if (card.bin == Bin.DELETE || card.bin == Bin.REVIEW) card.reason
                else if (card.labels.isEmpty()) "Unsorted"
                else card.labels.joinToString("  ·  ")
            holder.placeholder.text = when {
                item.mime == "application/pdf" -> "PDF"
                item.mime.startsWith("video/") -> "VIDEO"
                else -> "IMG"
            }
            holder.photo.visibility = View.GONE
            holder.photo.tag = item.uri
            if (item.mime.startsWith("image/") && item.available) loadThumbnail(item, holder.photo)
            holder.checkbox.setOnCheckedChangeListener(null)
            holder.checkbox.visibility = if (bin == Bin.DELETE && card.bin == Bin.DELETE &&
                item.mediaUri != null &&
                item.available) View.VISIBLE else View.GONE
            holder.checkbox.isChecked = item.id in selectedIds
            holder.checkbox.setOnCheckedChangeListener { _, checked ->
                if (checked) selectedIds.add(item.id) else selectedIds.remove(item.id)
                updateDeleteBar()
            }
            holder.itemView.setOnClickListener { detail(card) }
            holder.more.setOnClickListener { showItemMenu(card, holder.more) }
            if (position < 7 && animatedIds.add(item.id)) BeeHiveStyle.enter(holder.itemView, position)
        }
    }

    private fun loadThumbnail(item: ItemRow, image: ImageView) {
        val cached = synchronized(thumbnailCache) { thumbnailCache.get(item.uri) }
        if (cached != null) {
            image.setImageBitmap(cached)
            image.visibility = View.VISIBLE
            return
        }
        thumbnails.execute {
            val bitmap = runCatching {
                contentResolver.loadThumbnail(Uri.parse(item.uri), Size(dp(126), dp(126)), null)
            }.getOrNull() ?: runCatching {
                val file = File(requireNotNull(Uri.parse(item.uri).path))
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val edge = maxOf(info.size.width, info.size.height)
                    if (edge > 256) decoder.setTargetSize(maxOf(1, info.size.width * 256 / edge),
                        maxOf(1, info.size.height * 256 / edge))
                }
            }.getOrNull() ?: return@execute
            synchronized(thumbnailCache) { thumbnailCache.put(item.uri, bitmap) }
            runOnUiThread {
                if (!isDestroyed && image.tag == item.uri) {
                    image.setImageBitmap(bitmap)
                    image.alpha = 0f
                    image.visibility = View.VISIBLE
                    image.animate().alpha(1f).setDuration(180).start()
                }
            }
        }
    }

    private fun showItemMenu(card: Card, anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "View details")
            menu.add(0, 2, 1, "Keep")
            if (card.bin == Bin.DELETE) menu.add(0, 3, 2, "Move to recycle bin")
            else if (card.item.mediaUri != null) menu.add(0, 4, 2, "Move to Delete")
            if (card.bin == Bin.KEEP) menu.add(0, 5, 3, "Move to Review")
            if (card.item.cleanupChoice.isNotBlank())
                menu.add(0, 6, 4, "Use automatic suggestion")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> detail(card)
                    2 -> setCleanup(card.item, "keep")
                    3 -> requestTrash(setOf(card.item.id))
                    4 -> setCleanup(card.item, "queue")
                    5 -> setCleanup(card.item, "review")
                    6 -> setCleanup(card.item, "")
                }
                true
            }
            show()
        }
    }

    private fun detail(card: Card) {
        val item = card.item
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        body.addView(text(card.reason, 12f, BeeHiveStyle.YELLOW))
        space(body, 7)
        body.addView(text("${dateLabel(item.modified)}  ·  ${sizeLabel(item.size)}  ·  ${formatLabel(item.mime)}",
            12f, BeeHiveStyle.MUTED))
        val folder = item.mediaUri?.let { field(Uri.parse(it), MediaStore.MediaColumns.RELATIVE_PATH) }
            ?: if (Uri.parse(item.uri).scheme == "file")
                File(Uri.parse(item.uri).path.orEmpty()).parent else "Selected document"
        body.addView(text(folder ?: "Location unavailable", 11f, BeeHiveStyle.MUTED).apply {
            setPadding(0, dp(6), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        if (item.mime.startsWith("image/") && item.available) {
            space(body, 14)
            val preview = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = BeeHiveStyle.shape(this@MainActivity, BeeHiveStyle.SURFACE_HIGH, 12)
            }
            body.addView(preview, LinearLayout.LayoutParams(-1, dp(205)))
            thumbnails.execute {
                val bitmap = runCatching {
                    contentResolver.loadThumbnail(Uri.parse(item.uri), Size(720, 480), null)
                }.getOrNull() ?: return@execute
                runOnUiThread { if (!isDestroyed) preview.setImageBitmap(bitmap) }
            }
        }
        val signals = TextInsights.extract(item.ocrText)
        if (signals.isNotEmpty()) {
            space(body, 14)
            body.addView(text("FOUND IN TEXT", 10f, BeeHiveStyle.MUTED, true).apply {
                letterSpacing = 0.13f
            })
            for (signal in signals) {
                body.addView(text("${signal.label}  ·  ${signal.values.joinToString("  ·  ")}",
                    11f, BeeHiveStyle.TEXT).apply {
                    setPadding(0, dp(5), 0, 0)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
        }
        space(body, 16)
        body.addView(text("CATEGORIES", 10f, BeeHiveStyle.MUTED, true).apply {
            letterSpacing = 0.13f
        })
        var dialog: AlertDialog? = null
        for (category in Categories.all) {
            body.addView(CheckBox(this).apply {
                text = category
                textSize = 14f
                setTextColor(BeeHiveStyle.TEXT)
                buttonTintList = ColorStateList.valueOf(BeeHiveStyle.YELLOW)
                isChecked = category in card.labels
                setOnCheckedChangeListener { _, checked ->
                    work("Saving category…") {
                        dao.correct(CorrectionRow(item.id, category, checked))
                        updateIndex(dao.item(item.uri) ?: item)
                        runOnUiThread { showStatus("Category saved"); refresh() }
                    }
                }
            })
        }
        if (item.mime.startsWith("image/") && item.available) {
            space(body, 10)
            action("REVIEW PEOPLE", body, false, 46) {
                dialog?.dismiss()
                reviewPeople(item)
            }
        }
        space(body, 12)
        fun decision(label: String, filled: Boolean, task: () -> Unit) {
            action(label, body, filled, 46) { dialog?.dismiss(); task() }
            space(body, 7)
        }
        when (card.bin) {
            Bin.KEEP -> {
                decision("MOVE TO REVIEW", false) { setCleanup(item, "review") }
                if (item.mediaUri != null) decision("MOVE TO DELETE", false) { setCleanup(item, "queue") }
            }
            Bin.REVIEW -> {
                decision("KEEP", true) { setCleanup(item, "keep") }
                if (item.mediaUri != null && item.available)
                    decision("MOVE TO DELETE", false) { setCleanup(item, "queue") }
            }
            Bin.DELETE -> {
                decision("KEEP", false) { setCleanup(item, "keep") }
                if (item.mediaUri != null && item.available)
                    decision("MOVE TO RECYCLE BIN", true) { requestTrash(setOf(item.id)) }
            }
        }
        if (item.cleanupChoice.isNotBlank())
            decision("USE AUTOMATIC SUGGESTION", false) { setCleanup(item, "") }
        card.visualPeer?.takeIf { it.available }?.let { peer ->
            decision("OPEN SIMILAR FILE", false) { openItem(peer) }
        }
        if (item.ocrText.length >= 80)
            decision("FIND RELATED VERSION", false) { findRelatedVersion(item) }
        decision("RELATED FILES", false) { showRelatedFiles(item) }
        decision("OPEN ORIGINAL", false) { openItem(item) }
        val scroll = android.widget.ScrollView(this).apply { addView(body) }
        val builder = AlertDialog.Builder(this).setTitle(item.name).setView(scroll)
            .setPositiveButton("Done", null)
        if (scopeCollectionId != 0L) builder.setNeutralButton("Remove from collection") { _, _ ->
            work("Removing collection reference…") {
                dao.remove(MembershipRow(scopeCollectionId, item.id))
                runOnUiThread { showStatus("Removed from collection; original kept"); refresh() }
            }
        }
        dialog = builder.create()
        showDialog(requireNotNull(dialog))
    }

    private fun reviewPeople(item: ItemRow) {
        work("Checking faces…") {
            val refs = FaceProfiles.references(friends)
            if (refs.isEmpty()) {
                runOnUiThread { showStatus("Enrol a person from the menu first") }
                return@work
            }
            val faces = engine.features(Uri.parse(item.uri))
            val people = refs.map(FaceReference::person).distinct().sorted()
            val candidates = FaceMatching.candidates(faces, refs).associateBy { it.person }
            runOnUiThread {
                if (faces.isEmpty()) {
                    showStatus("No face was found in this photo")
                    return@runOnUiThread
                }
                val choices = people.map { person ->
                    val decision = FaceProfiles.decision(friends, item, person)
                    val candidate = candidates[person]
                    val status = when (decision) {
                        "confirm" -> "Confirmed by you"
                        "reject" -> "Rejected by you"
                        else -> when {
                            candidate?.confident == true -> "Suggested match"
                            candidate != null -> "Uncertain match"
                            else -> "No match"
                        }
                    }
                    "$person  ·  $status"
                }.toTypedArray()
                showDialog(AlertDialog.Builder(this).setTitle("People in this photo")
                    .setItems(choices) { _, index ->
                        val person = people[index]
                        showDialog(AlertDialog.Builder(this).setTitle(person)
                            .setItems(arrayOf("Confirm in this photo", "Not this person",
                                "Use automatic match")) { _, choice ->
                                savePersonDecision(item, person, when (choice) {
                                    0 -> "confirm"
                                    1 -> "reject"
                                    else -> null
                                }, if (faces.size == 1) faces.single() else null)
                            }.setNegativeButton("Cancel", null).create())
                    }.setNegativeButton("Close", null).create())
            }
        }
    }

    private fun savePersonDecision(item: ItemRow, person: String, choice: String?,
                                   singleFace: FloatArray?) {
        work("Saving person correction…") {
            val current = dao.item(item.uri) ?: item
            FaceProfiles.setDecision(friends, current, person, choice)
            val learned = if (choice == "confirm" && singleFace != null)
                FaceProfiles.learnSingleFace(friends, current, person, singleFace) else false
            val refs = FaceProfiles.references(friends)
            val faces = engine.features(Uri.parse(current.uri))
            val candidates = FaceMatching.candidates(faces, refs)
            val outcome = FaceMatching.resolve(candidates,
                FaceProfiles.decisions(friends, current, refs.map(FaceReference::person).distinct()))
            dao.setFaceState(current.id, outcome.protected, outcome.review)
            dao.clearPeopleSuggestion(current.id)
            if (outcome.protected) dao.suggest(listOf(SuggestionRow(current.id, "People")))
            updateIndex(current)
            runOnUiThread {
                showStatus(if (choice == "confirm") "$person confirmed in this photo"
                    else if (choice == "reject") "$person removed from this photo"
                    else "Automatic match restored")
                refresh()
                if (learned && hasSomeMediaAccess()) startScan(true)
            }
        }
    }

    private fun openItem(item: ItemRow) {
        runCatching {
            val uri = Uri.parse(item.uri)
            val openUri = if (uri.scheme == "file") FileProvider.getUriForFile(this,
                "$packageName.files", File(requireNotNull(uri.path))) else uri
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(openUri, item.mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }.onFailure { showStatus("Original is unavailable") }
    }

    private fun findRelatedVersion(item: ItemRow) {
        work("Comparing recognised text…") {
            val match = DocumentVersions.find(item, dao.allItems())
            runOnUiThread {
                if (match == null) {
                    showStatus("No related text version found")
                    return@runOnUiThread
                }
                val changes = buildString {
                    append("Possible related version: ${match.item.name}\n")
                    append("Text overlap: ${match.overlap}%\n\n")
                    if (match.onlyHere.isNotEmpty()) {
                        append("Only in this file:\n")
                        match.onlyHere.forEach { append("• $it\n") }
                    }
                    if (match.onlyThere.isNotEmpty()) {
                        append("\nOnly in the related file:\n")
                        match.onlyThere.forEach { append("• $it\n") }
                    }
                }
                showDialog(AlertDialog.Builder(this).setTitle("Compare text versions")
                    .setMessage(changes)
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Open related file") { _, _ -> openItem(match.item) }
                    .create())
            }
        }
    }

    private fun showRelatedFiles(item: ItemRow) {
        work("Finding connected files…") {
            val items = dao.allItems()
            val memberships = HashMap<Long, MutableMap<Long, String>>()
            for (collection in dao.collections()) {
                for (memberId in dao.membershipIds(collection.id)) {
                    memberships.getOrPut(memberId) { HashMap() }[collection.id] = collection.name
                }
            }
            val suggestions = dao.allSuggestions().groupBy { it.itemId }
            val corrections = dao.allCorrections().groupBy { it.itemId }
            val contexts = items.map { candidate ->
                val categories = suggestions[candidate.id].orEmpty()
                    .mapTo(mutableSetOf()) { it.category }
                for (choice in corrections[candidate.id].orEmpty()) {
                    if (choice.included) categories += choice.category else categories -= choice.category
                }
                RelatedContext(candidate, memberships[candidate.id].orEmpty(), categories)
            }
            val related = RelatedFiles.find(item.id, contexts)
            runOnUiThread {
                if (related.isEmpty()) {
                    showStatus("No strongly related files found")
                    return@runOnUiThread
                }
                val labels = related.map { match ->
                    "${match.item.name}\n${match.reasons.joinToString(" · ")}"
                }.toTypedArray()
                showDialog(AlertDialog.Builder(this).setTitle("Related files")
                    .setItems(labels) { _, index -> openItem(related[index].item) }
                    .setNegativeButton("Close", null).create())
            }
        }
    }

    private fun setCleanup(item: ItemRow, choice: String) {
        work("Saving decision…") {
            val current = dao.item(item.uri) ?: item
            dao.updateItem(current.copy(cleanupChoice = choice))
            runOnUiThread {
                selectedIds.remove(item.id)
                showStatus(when (choice) {
                    "keep" -> "Moved to Keep"
                    "queue" -> "Moved to Delete; file is still on your phone"
                    "" -> "Automatic suggestion restored"
                    else -> "Moved to Review"
                })
                refresh()
            }
        }
    }

    private fun requestTrash(ids: Set<Long>) {
        if (ids.isEmpty()) return
        work("Checking selected files…") {
            val cards = makeCards(dao.allItems()).associateBy { it.item.id }
            val candidates = ids.mapNotNull(cards::get).filter { it.bin == Bin.DELETE }
            val eligible = candidates.filter { card ->
                val item = card.item
                if (item.mediaUri == null || !item.available || !canRead(Uri.parse(item.uri))) return@filter false
                if (item.cleanupChoice == "queue") return@filter true
                item.hash != null && card.retained != null && runCatching {
                    hash(Uri.parse(item.uri)) == item.hash &&
                        hash(Uri.parse(card.retained.uri)) == item.hash
                }.getOrDefault(false)
            }
            if (eligible.isEmpty()) {
                runOnUiThread { showStatus("No selected files can enter Android Trash") }
                return@work
            }
            val batch = eligible.take(500)
            val request = MediaStore.createTrashRequest(contentResolver,
                batch.map { Uri.parse(requireNotNull(it.item.mediaUri)) }, true)
            runOnUiThread {
                pendingTrash = batch.map { it.item.id }.toSet()
                pendingTrashQueue = eligible.drop(500).map { it.item.id }
                startIntentSenderForResult(request.intentSender, 3, null, 0, 0, 0)
            }
        }
    }

    override fun onDestroy() {
        pendingSearch?.let(searchHandler::removeCallbacks)
        scanWork.removeObserver(scanObserver)
        thumbnails.shutdown()
        worker.shutdown()
        super.onDestroy()
    }
}
