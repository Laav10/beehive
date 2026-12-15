package dev.gallerykeeper

import android.content.Context
import androidx.work.WorkerParameters

// Existing WorkManager jobs store this class name. Keep them resumable after the rename.
class DeviceScanWorker(context: Context, params: WorkerParameters) :
    dev.beehive.DeviceScanWorker(context, params)
