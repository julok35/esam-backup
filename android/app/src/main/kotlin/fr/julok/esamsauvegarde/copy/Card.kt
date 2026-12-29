package fr.julok.esamsauvegarde.copy

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import fr.julok.esamsauvegarde.core.storage.ReadChannel
import fr.julok.esamsauvegarde.core.storage.ReadableFile
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import java.util.Locale

data class CardVideo(val documentId: String, val name: String, val size: Long)

/** Carte source, en lecture seule : cette classe ne contient aucune méthode d'écriture. */
internal class Card(private val resolver: ContentResolver, private val tree: Uri) {

    /** Parcourt la carte une seule fois. Les vidéos les plus grosses d'abord. */
    fun listVideos(): List<CardVideo> {
        val videos = mutableListOf<CardVideo>()
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        val seen = folders.toMutableSet()
        while (folders.isNotEmpty()) {
            for (entry in Documents.children(resolver, tree, folders.removeFirst(), StorageSide.SOURCE)) {
                when {
                    // Fichiers techniques et corbeilles : jamais des vidéos de la caméra.
                    entry.name.startsWith(".") -> Unit
                    entry.isFolder -> if (seen.add(entry.id)) folders.addLast(entry.id)
                    entry.isVideo() -> videos += CardVideo(entry.id, entry.name, entry.size)
                }
            }
        }
        return videos.sortedByDescending { it.size }
    }

    fun file(video: CardVideo): ReadableFile = CardFile(video)

    private fun DocumentEntry.isVideo() = mimeType.startsWith("video/") ||
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS

    private inner class CardFile(private val video: CardVideo) : ReadableFile {
        override val name = video.name
        override val declaredSize = video.size

        override fun open(): ReadChannel = storageCall(StorageSide.SOURCE, "ouverture") {
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, video.documentId)
            val descriptor = resolver.openFileDescriptor(uri, "r")
                ?: throw StorageException(StorageSide.SOURCE, StorageProblem.DISCONNECTED, "ouverture refusée")
            DescriptorReader(descriptor, StorageSide.SOURCE)
        }
    }

    private companion object {
        val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "mts", "m2ts", "avi", "mkv", "insv", "360", "lrv")
    }
}
