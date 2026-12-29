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
import java.io.FileNotFoundException
import kotlin.concurrent.thread

/**
 * Note le débranchement du SSD tant que l'appli est ouverte. Les deux sources d'Android sont
 * écoutées : l'une ou l'autre peut rester muette selon l'appareil. Sans nouvelle, rien n'est affirmé.
 *
 * Android peut livrer la nouvelle en retard, le SSD déjà rebranché et relu : elle ne prouverait alors
 * plus rien (constaté à l'essai). Elle n'est donc qu'un signal : seul compte un SSD absent à l'instant
 * où l'on regarde.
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
        // Hors du fil de l'écran : un support qui disparaît peut faire attendre.
        if (volumeId != null) thread(name = "esam-debranchement") { check(context, volumeId) }
    }

    /** Regarde maintenant si le SSD de la dernière copie est absent. À appeler aussi à intervalles réguliers. */
    fun check(context: Context, volumeId: String? = null) {
        val memory = CopyMemory(context)
        val done = memory.done ?: return
        if (done.unpluggedSince || done.volume.isEmpty() || CopyService.isBusy) return
        if (volumeId != null && !volumeId.equals(done.volume, ignoreCase = true)) return
        if (!isAbsent(context, done)) return
        memory.setUnplugged(true)
        CopyModel.refresh(context)
    }

    /** Vrai si Android ne connaît plus ce volume et si le fichier ne s'ouvre plus. Au moindre doute, faux. */
    private fun isAbsent(context: Context, done: DoneCopy): Boolean {
        val listed = context.getSystemService(StorageManager::class.java).storageVolumes
            .any { it.uuid.equals(done.volume, ignoreCase = true) && it.state !in GONE }
        if (listed) return false
        return try {
            context.contentResolver.openFileDescriptor(done.file, "r")?.close()
            false
        } catch (_: FileNotFoundException) {
            true
        } catch (_: IllegalArgumentException) {
            // Réponse du fournisseur de fichiers quand le support du dossier choisi n'existe plus.
            true
        } catch (_: Exception) {
            false
        }
    }
}
