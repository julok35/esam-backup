package fr.julok.esamsauvegarde.core.presence

import fr.julok.esamsauvegarde.core.backup.CopyStage
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.index.ImportCandidate
import fr.julok.esamsauvegarde.core.index.IndexEntry
import fr.julok.esamsauvegarde.core.index.MediaIndex
import fr.julok.esamsauvegarde.core.queue.FileProgress
import fr.julok.esamsauvegarde.core.queue.ItemStatus
import fr.julok.esamsauvegarde.core.queue.QueueItem
import fr.julok.esamsauvegarde.core.queue.SourcePart
import fr.julok.esamsauvegarde.core.storage.StorageException
import fr.julok.esamsauvegarde.core.storage.StorageProblem
import fr.julok.esamsauvegarde.core.storage.StorageSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les trois voyants, vus depuis chaque support. Le vert n'apparaît jamais sans preuve. */
class PresenceBookTest {
    private val sha = "a".repeat(64)
    private val date = 1_760_000_000_000
    private val cardPath = "DCIM/DJI_001/DJI_1_W.MP4"
    private val ssdPath = "01 - Secours/2026/2026-10-18 Dolly/Drone/DJI_1_W.MP4"
    private val uri = "content://ssd/1"

    private val entry = IndexEntry(sha, 10, "DJI_1_W.MP4", date, ssdPath, "Drone", "2026-10-18 Dolly", "2026-10-18T10:00:00.000Z")
    private val onDrive = driveFile()

    private val fromCard = SeenFile(Place.CARD, cardPath, "DJI_1_W.MP4", 10, date, cardPath)
    private val fromSsd = SeenFile(Place.SSD, uri, "DJI_1_W.MP4", 10, date + 60_000, ssdPath)
    private val fromDrive = SeenFile(Place.DRIVE, "d1", "DJI_1_W.MP4", 10, sha256 = sha)

    private val card = CardFiles(listOf(ImportCandidate("DJI_1_W.MP4", 10, date + 1_000, cardPath)))
    private val emptyCard = CardFiles(emptyList())
    private val ssd = ssd(entry)
    private val emptySsd = SsdFiles(MediaIndex()) { null }
    private val drive = DriveFiles(listOf(onDrive))
    private val emptyDrive = DriveFiles(emptyList())

    private fun driveFile(sha256: String? = sha, id: String = "d1", name: String = "DJI_1_W.MP4") =
        DriveItem(id, name, "video/mp4", "partage", null, 10, sha256, false)

    private fun ssd(vararg entries: IndexEntry, sizes: Map<String, Long> = entries.associate { it.path to it.size }) =
        SsdFiles(MediaIndex(entries.toList())) { sizes[it] }

    private fun item(
        status: ItemStatus = ItemStatus.PENDING, sha256: String? = sha, fileId: String? = null, problem: String? = null, source: String = uri,
    ) = QueueItem(
        1, 1, 1, "DJI_1_W.MP4", "2026", listOf(SourcePart(source, 10)), 10,
        UploadState("", source, "DJI_1_W.MP4", "video/mp4", "", 0, size = 10, lastModified = date + 60_000, sha256 = sha256, attemptId = "essai-1", fileId = fileId),
        status, problem = problem,
    )

    private fun signals(file: SeenFile, inventory: Inventory, activity: Activity = Activity()) =
        PresenceBook(inventory, activity).of(file).let { all -> Place.entries.map { all.getValue(it).signal } }

    private fun cloud(file: SeenFile, inventory: Inventory, activity: Activity) = PresenceBook(inventory, activity).of(file).getValue(Place.DRIVE)

    @Test
    fun `partout et conforme, vu depuis chacun des trois supports`() {
        val all = listOf(Signal.CONFORM, Signal.CONFORM, Signal.CONFORM)
        for (file in listOf(fromCard, fromSsd, fromDrive)) assertEquals(file.toString(), all, signals(file, Inventory(card, ssd, drive)))
    }

    @Test
    fun `absent des autres supports, vu depuis chacun des trois`() {
        assertEquals(listOf(Signal.CONFORM, Signal.NOT_YET, Signal.NOT_YET), signals(fromCard, Inventory(card, emptySsd, emptyDrive)))
        assertEquals(listOf(Signal.ABSENT, Signal.CONFORM, Signal.NOT_YET), signals(fromSsd, Inventory(emptyCard, ssd, emptyDrive)))
        val gone = ssd(entry, sizes = emptyMap())
        assertEquals(listOf(Signal.ABSENT, Signal.ABSENT, Signal.CONFORM), signals(fromDrive, Inventory(emptyCard, gone, drive)))
    }

    @Test
    fun `neutre avant toute sauvegarde de la carte, rouge des qu'un fichier devrait y etre`() {
        val newPath = "DCIM/DJI_001/DJI_2_W.MP4"
        val new = fromCard.copy(key = newPath, path = newPath, name = "DJI_2_W.MP4")
        val both = CardFiles(listOf(ImportCandidate("DJI_1_W.MP4", 10, date, cardPath), ImportCandidate("DJI_2_W.MP4", 10, date, newPath)))
        fun of(file: SeenFile, ssd: SsdFiles?, activity: Activity = Activity()) = signals(file, Inventory(both, ssd, emptyDrive), activity).drop(1)
        val neutral = listOf(Signal.NOT_YET, Signal.NOT_YET)
        val missing = listOf(Signal.ABSENT, Signal.ABSENT)

        assertEquals("carte jamais sauvegardée", neutral, of(new, emptySsd))
        assertEquals("carte déjà sauvegardée, sans ce fichier", missing, of(new, ssd))
        assertEquals("sauvegarde en cours, il attend son tour", neutral, of(new, ssd, Activity(backupRunning = true)))
        // Copié puis perdu : rouge sur le SSD, même pendant une autre sauvegarde.
        val gone = ssd(entry, sizes = emptyMap())
        for (running in listOf(false, true)) assertEquals(Signal.ABSENT, of(fromCard, gone, Activity(backupRunning = running)).first())
        // Le même nom et la même taille sont dans l'index à une autre date : c'était peut-être lui.
        assertEquals(missing, of(fromCard.copy(mtime = date + 3_600_000), gone))
        // Index illisible, ou SSD débranché : rien ne prouve que le fichier n'était pas attendu.
        assertEquals(missing, of(new, SsdFiles(MediaIndex(), indexLost = true) { null }))
        assertEquals(listOf(Signal.UNKNOWN, Signal.ABSENT), of(new, null))
    }

    @Test
    fun `envoye puis efface de Drive, rouge meme quand la file a ete videe`() {
        fun noted(sent: Set<String>?) = SsdFiles(MediaIndex(listOf(entry)), sentBefore = sent) { 10 }
        for (file in listOf(fromCard, fromSsd)) {
            assertEquals("jamais envoyé", Signal.NOT_YET, signals(file, Inventory(card, noted(emptySet()), emptyDrive))[2])
            assertEquals("confirmé par Drive autrefois", Signal.ABSENT, signals(file, Inventory(card, noted(setOf(sha)), emptyDrive))[2])
            assertEquals("fiches illisibles", Signal.ABSENT, signals(file, Inventory(card, noted(null), emptyDrive))[2])
        }
    }

    @Test
    fun `le signe neutre n'est ni vert, ni rouge, ni clignotant`() {
        for (phase in listOf(0f, 0.3f, 0.5f, 1f)) assertEquals(Lamp(Tint.GREY), lamp(Signal.NOT_YET, phase))
        assertEquals(false, Signal.NOT_YET.isMoving)
    }

    @Test
    fun `support non lu, jamais annonce absent ni present`() {
        assertEquals(listOf(Signal.CONFORM, Signal.UNKNOWN, Signal.UNKNOWN), signals(fromCard, Inventory(card)))
        assertEquals(listOf(Signal.UNKNOWN, Signal.CONFORM, Signal.UNKNOWN), signals(fromSsd, Inventory(ssd = ssd)))
        // Présent dans Drive, mais l'original n'est connu que du SSD, débranché.
        assertEquals(listOf(Signal.UNKNOWN, Signal.UNKNOWN, Signal.UNPROVEN), signals(fromDrive, Inventory(drive = drive)))
        val unplugged = SsdFiles(MediaIndex(listOf(entry))) { throw StorageException(StorageSide.DESTINATION, StorageProblem.DISCONNECTED, "test") }
        assertEquals(Signal.UNKNOWN, signals(fromCard, Inventory(card, unplugged, drive))[1])
    }

    @Test
    fun `fichier efface ou tronque sur le SSD, plus jamais vert`() {
        assertEquals(Signal.ABSENT, signals(fromCard, Inventory(card, ssd(entry, sizes = emptyMap())))[1])
        assertEquals(Signal.ABSENT, signals(fromCard, Inventory(card, ssd(entry, sizes = mapOf(ssdPath to 9))))[1])
        assertEquals(Signal.DIFFERENT, signals(fromSsd.copy(size = 9), Inventory(card, ssd))[1])
    }

    @Test
    fun `meme nom et meme taille sans preuve, a controler`() {
        // Carte dont la date a changé : le nom et la taille ne prouvent rien.
        val touched = fromCard.copy(mtime = date + 3_600_000)
        assertEquals(listOf(Signal.CONFORM, Signal.UNPROVEN, Signal.UNPROVEN), signals(touched, Inventory(card, ssd, drive)))
        // Copié à la main sur le SSD : absent de l'index.
        assertEquals(listOf(Signal.UNPROVEN, Signal.UNPROVEN, Signal.UNPROVEN), signals(fromSsd, Inventory(card, emptySsd, drive)))
        // Même nom, même taille, autre contenu dans Drive : ce n'est pas ce fichier.
        val other = DriveFiles(listOf(driveFile(sha256 = "b".repeat(64))))
        assertEquals(Signal.ABSENT, signals(fromCard, Inventory(card, ssd, other))[2])
    }

    @Test
    fun `deux fichiers de la carte pour une seule copie, aucun des deux n'est dit sauvegarde`() {
        val twinPath = "DCIM/DJI_002/DJI_1_W.MP4"
        val twin = fromCard.copy(key = twinPath, path = twinPath)
        val twins = CardFiles(listOf(ImportCandidate("DJI_1_W.MP4", 10, date, cardPath), ImportCandidate("DJI_1_W.MP4", 10, date, twinPath)))
        for (file in listOf(fromCard, twin)) {
            assertEquals(listOf(Signal.CONFORM, Signal.UNPROVEN, Signal.UNPROVEN), signals(file, Inventory(twins, ssd, drive)))
        }
        // Leurs deux contenus sont là : chacun a sa copie.
        val both = ssd(entry, entry.copy(sha256 = "b".repeat(64), path = ssdPath.replace("_W", "_W_2")))
        for (file in listOf(fromCard, twin)) assertEquals(Signal.CONFORM, signals(file, Inventory(twins, both, drive))[1])
    }

    @Test
    fun `copie venue d'un autre dossier ou d'une autre seconde, le fichier de la carte n'est pas dit sauvegarde`() {
        for (other in listOf(entry.copy(cardPath = "DCIM/DJI_002/DJI_1_W.MP4"), entry.copy(cardPath = cardPath, mtime = date - 1_000))) {
            val inventory = Inventory(card, ssd(other), drive)
            assertEquals(listOf(Signal.CONFORM, Signal.UNPROVEN, Signal.UNPROVEN), signals(fromCard, inventory))
            assertEquals(Signal.UNPROVEN, signals(fromSsd, inventory).first())
        }
        val own = Inventory(CardFiles(listOf(ImportCandidate("DJI_1_W.MP4", 10, date, cardPath))), ssd(entry.copy(cardPath = cardPath)), drive)
        assertEquals(List(3) { Signal.CONFORM }, signals(fromCard, own))
    }

    @Test
    fun `copie vers le SSD, puis relecture, puis terminee`() {
        val start = Inventory(card, emptySsd, emptyDrive)
        fun ssdSignal(file: SeenFile, stage: CopyStage) = signals(file, start, Activity(CopyInProgress(cardPath, stage)))[1]
        assertEquals(Signal.TRANSFERRING, ssdSignal(fromCard, CopyStage.COPYING))
        assertEquals(Signal.CHECKING, ssdSignal(fromCard, CopyStage.CHECKING))
        assertEquals(Signal.NOT_YET, ssdSignal(fromCard.copy(path = "DCIM/autre.MP4", name = "autre.MP4"), CopyStage.COPYING))
        val partial = fromSsd.copy(name = "DJI_1_W.MP4.esam-partiel", path = "$ssdPath.esam-partiel", size = 4)
        assertEquals(Signal.TRANSFERRING, ssdSignal(partial, CopyStage.COPYING))
        assertEquals(Signal.ABSENT, signals(partial, start)[1])
        assertEquals(Signal.CONFORM, signals(fromCard, start.copy(ssd = emptySsd.with(listOf(entry))))[1])
    }

    @Test
    fun `envoi vers Drive, de l'attente au controle`() {
        val start = Inventory(card, ssd, emptyDrive)
        fun during(stage: FileProgress.Stage) = Activity(queue = listOf(item()), sending = mapOf(1L to FileProgress(stage, 4)))
        for (file in listOf(fromCard, fromSsd)) {
            assertEquals(Presence(Signal.NOT_YET, "En attente d'envoi."), cloud(file, start, Activity(queue = listOf(item()))))
            // Déjà arrivé une fois, puis remis en file : il devrait être dans Drive.
            val again = Activity(queue = listOf(item(ItemStatus.SENT).copy(id = 2), item()), arrivedBefore = setOf("essai-1"))
            assertEquals(Presence(Signal.ABSENT, "En attente d'envoi."), cloud(file, start, again))
            assertEquals(Signal.TRANSFERRING, cloud(file, start, during(FileProgress.Stage.PREPARING)).signal)
            assertEquals(Presence(Signal.TRANSFERRING, "Envoi en cours : 40 %."), cloud(file, start, during(FileProgress.Stage.SENDING)))
            assertEquals(Signal.CHECKING, cloud(file, start, during(FileProgress.Stage.CHECKING)).signal)
        }
        val failed = Activity(queue = listOf(item(ItemStatus.FAILED, problem = "Drive plein.")))
        assertEquals(Presence(Signal.ABSENT, "Échec de l'envoi. Drive plein."), cloud(fromCard, start, failed))
        assertEquals(Signal.UNPROVEN, cloud(fromCard, start, Activity(queue = listOf(item(fileId = "d1")))).signal)
        assertEquals(Signal.CHECKING, cloud(fromDrive, start.copy(drive = drive), Activity(queue = listOf(item(fileId = "d1")))).signal)
    }

    @Test
    fun `envoi suivi par le nom tant que l'empreinte manque, sans jamais le dire verifie`() {
        val sending = mapOf(1L to FileProgress(FileProgress.Stage.SENDING, 4))
        val unknown = Inventory(card, null, emptyDrive)
        assertEquals(Signal.TRANSFERRING, cloud(fromCard, unknown, Activity(queue = listOf(item()), sending = sending)).signal)
        val arrived = Activity(queue = listOf(item(ItemStatus.SENT)), arrivedBefore = emptySet())
        assertEquals(Signal.ABSENT, cloud(fromCard, unknown, arrived).signal)
    }

    @Test
    fun `envoi arrive depuis la lecture de Drive, compte, un ancien doit etre dans la liste`() {
        val start = Inventory(card, ssd, emptyDrive)
        val queue = listOf(item(ItemStatus.SENT))
        assertEquals(Signal.CONFORM, cloud(fromCard, start, Activity(queue = queue, arrivedBefore = emptySet())).signal)
        assertEquals(Signal.ABSENT, cloud(fromCard, start, Activity(queue = queue, arrivedBefore = setOf("essai-1"))).signal)
        assertEquals(Signal.UNKNOWN, cloud(fromCard, start.copy(drive = null), Activity(queue = queue)).signal)
    }

    @Test
    fun `Drive n'a pas encore calcule l'empreinte, controle en cours`() {
        val start = Inventory(card, ssd, DriveFiles(listOf(driveFile(sha256 = null))))
        assertEquals(Signal.CHECKING, signals(fromCard, start)[2])
        assertEquals(Signal.CHECKING, signals(fromDrive.copy(sha256 = null), start)[2])
    }

    @Test
    fun `seule copie de Drive marquee abimee, pas de vert`() {
        val marked = DriveFiles(listOf(driveFile(name = "DJI_1_W (abîmé, ne pas utiliser).MP4")))
        assertEquals(Signal.ABSENT, signals(fromCard, Inventory(card, ssd, marked)).last())
    }

    @Test
    fun `fichier copie a la main puis envoye, reconnu par son empreinte d'envoi`() {
        val sent = Activity(queue = listOf(item(ItemStatus.SENT)), arrivedBefore = setOf("essai-1"))
        val byHand = fromSsd.copy(path = null)
        assertEquals(listOf(Signal.ABSENT, Signal.UNPROVEN, Signal.CONFORM), signals(byHand, Inventory(emptyCard, emptySsd, drive), sent))
        assertEquals(listOf(Signal.ABSENT, Signal.UNPROVEN, Signal.CONFORM), signals(fromDrive, Inventory(emptyCard, emptySsd, drive), sent))
        // Fichier modifié depuis l'envoi : l'empreinte ne vaut plus.
        assertEquals(Signal.UNPROVEN, signals(byHand.copy(mtime = 5), Inventory(emptyCard, emptySsd, drive), sent)[2])
    }

    @Test
    fun `video decoupee par l'appli web`() {
        val split = entry.copy(parts = 2)
        val sizes = mapOf("$ssdPath.001" to 6L, "$ssdPath.002" to 4L)
        assertEquals(Signal.CONFORM, signals(fromCard, Inventory(card, ssd(split, sizes = sizes)))[1])
        assertEquals(Signal.ABSENT, signals(fromCard, Inventory(card, ssd(split, sizes = sizes - "$ssdPath.002")))[1])
        assertEquals(Signal.CONFORM, signals(fromSsd.copy(path = "$ssdPath.001", parts = 2), Inventory(card, ssd(split, sizes = sizes)))[1])
    }

    @Test
    fun `clignotements`() {
        assertEquals(Lamp(Tint.GREEN), lamp(Signal.CONFORM, 0.3f))
        assertEquals(Lamp(Tint.RED), lamp(Signal.ABSENT, 0.3f))
        assertEquals(setOf(Tint.ORANGE), listOf(0f, 0.25f, 0.5f, 1f).map { lamp(Signal.TRANSFERRING, it).tint }.toSet())
        assertTrue(lamp(Signal.TRANSFERRING, 0.5f).strength < 0.2f)
        assertEquals(listOf(Tint.ORANGE, Tint.GREEN, Tint.ORANGE), listOf(0.2f, 0.5f, 0.8f).map { lamp(Signal.CHECKING, it).tint })
        // Animations coupées sur le téléphone : la phase reste à un bout. Ni vert, ni éteint.
        for (phase in listOf(0f, 1f)) {
            assertEquals(Lamp(Tint.ORANGE), lamp(Signal.CHECKING, phase))
            assertEquals(Lamp(Tint.ORANGE), lamp(Signal.TRANSFERRING, phase))
        }
    }
}
