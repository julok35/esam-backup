package fr.julok.esamsauvegarde.copy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/**
 * Note le débranchement du SSD tant que l'appli est ouverte. Les deux sources d'Android sont
 * écoutées : l'une ou l'autre peut rester muette selon l'appareil. Sans nouvelle, rien n'est affirmé.
 */
internal object UnplugWatcher {
    private val GONE = setOf(
        Environment.MEDIA_UNMOUNTED,
        Environment.MEDIA_BAD_REMOVAL,
        Environment.MEDIA_REMOVED,
    )
    private var started = false

    /** À appeler depuis le fil principal. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        app.getSystemService(StorageManager::class.java).registerStorageVolumeCallback(
            app.mainExecutor,
            object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    if (volume.state in GONE) onGone(app, volume.uuid)
                }
            },
        )
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val volume = IntentCompat.getParcelableExtra(
                    intent, StorageVolume.EXTRA_STORAGE_VOLUME, StorageVolume::class.java,
                )
                onGone(app, volume?.uuid)
            }
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun onGone(context: Context, volumeId: String?) {
        val memory = CopyMemory(context)
        val done = memory.done ?: return
        if (volumeId != null && volumeId.equals(done.volume, ignoreCase = true)) {
            memory.setUnplugged(true)
            CopyModel.refresh(context)
        }
    }
}
