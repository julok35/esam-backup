package fr.julok.esamsauvegarde.drive

import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.google.android.gms.auth.api.identity.AuthorizationResult
import fr.julok.esamsauvegarde.backup.noticeGone
import fr.julok.esamsauvegarde.copy.CopyMemory
import fr.julok.esamsauvegarde.copy.volumeId
import fr.julok.esamsauvegarde.core.copy.TEMPORARY_SUFFIX
import fr.julok.esamsauvegarde.core.copy.VolumeRules
import fr.julok.esamsauvegarde.core.drive.AccessTokens
import fr.julok.esamsauvegarde.core.drive.DriveClient
import fr.julok.esamsauvegarde.core.drive.DriveErrorKind
import fr.julok.esamsauvegarde.core.drive.DriveException
import fr.julok.esamsauvegarde.core.drive.DriveItem
import fr.julok.esamsauvegarde.core.drive.DriveUpload
import fr.julok.esamsauvegarde.core.drive.UploadConfig
import fr.julok.esamsauvegarde.core.drive.UploadControl
import fr.julok.esamsauvegarde.core.drive.UploadState
import fr.julok.esamsauvegarde.core.drive.UploadStateStore
import fr.julok.esamsauvegarde.core.drive.UploadStatus
import fr.julok.esamsauvegarde.core.journal.Journal
import fr.julok.esamsauvegarde.core.storage.StorageException
import java.io.IOException
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Résultat d'une action lancée depuis l'écran. */
data class ActionMessage(val text: String, val isError: Boolean)

/** Actions de l'essai A. Une seule à la fois, poursuivie même si l'écran est recréé. */
object DriveEssay {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private val mutableBusy = MutableStateFlow<String?>(null)
    private val mutableMessage = MutableStateFlow<ActionMessage?>(null)
    private val http by lazy { DriveClient.newHttpClient() }

    /** Phrase décrivant l'action en cours, ou null. */
    internal val busy: StateFlow<String?> = mutableBusy.asStateFlow()
    internal val message: StateFlow<ActionMessage?> = mutableMessage.asStateFlow()

    /** Arrête l'envoi. Il pourra être repris. Rien n'est supprimé sur Drive. */
    fun cancel(context: Context) = cancel(context, forget = false)

    /** Avec [forget], oublie aussi l'avancement : un prochain envoi repartira du début. */
    internal fun cancel(context: Context, forget: Boolean) {
        val running = UploadJobService.cancelByUser(forget)
        context.getSystemService(JobScheduler::class.java).cancel(UploadJobService.JOB_ID)
        if (!running && forget) UploadStateFile.get(context).clear()
    }

    /** Ouvre les écrans de Google par [show], ou traite tout de suite la réponse s'ils sont inutiles. */
    internal fun chooseFolder(context: Context, show: (PendingIntent) -> Unit) =
        act("Ouverture de Google...") {
            if (UploadJobService.isBusy(context)) return@act busyUpload()
            forgetConsent(context)
            val result = GoogleAuth(context).requestFolder()
            val screens = result.pendingIntent
            if (result.hasResolution() && screens != null) {
                withContext(Dispatchers.Main) { show(screens) }
                null
            } else {
                acceptFolder(context, result)
            }
        }

    /**
     * Avant d'ouvrir les écrans de Google : un nouvel accord peut être donné sans que l'appli l'apprenne (réseau
     * coupé juste après). La date et les preuves de l'ancien ne valent donc plus rien dès maintenant.
     */
    internal fun forgetConsent(context: Context) = DriveSettingsStore.get(context).update {
        it.copy(
            consentAtMs = null,
            lastsSevenDays = Check(),
            renewedScreenOffRunId = it.renewedScreenOffRunId?.takeIf { id -> id.startsWith(RENEWAL_FAILED) },
        )
    }

    internal fun onFolderAnswer(context: Context, data: Intent?) = act("Contrôle du dossier choisi...") {
        if (data == null) return@act problem("Connexion annulée.")
        acceptFolder(context, GoogleAuth(context).readFolderAnswer(data))
    }

    private fun acceptFolder(context: Context, result: AuthorizationResult): ActionMessage {
        val store = DriveSettingsStore.get(context)
        val token = result.accessToken ?: return problem("Google n'a pas donné l'autorisation. Réessayez.")
        val client = newClient(JustGrantedToken(token))
        val email = client.about().email
        val now = System.currentTimeMillis()
        // L'accord vient d'être redonné : le délai de 7 jours repart, même si le dossier est refusé.
        store.update {
            if (it.email == email) it.copy(consentAtMs = now, lastsSevenDays = Check()) else it
        }
        val ids = GoogleAuth.pickedIds(result)
        if (ids.isEmpty()) return problem("Aucun dossier choisi. Recommencez et choisissez le dossier de l'année.")
        if (ids.size > 1) return problem("Plusieurs éléments choisis. Recommencez et choisissez un seul dossier.")
        val item = client.getItem(ids.single())
        if (!item.isFolder) return problem("« ${item.name} » n'est pas un dossier. Recommencez.")
        if (item.trashed) {
            noticeGone(context, item.id, isFolder = true, drive = client)
            return problem("Ce dossier est dans la corbeille de Drive : ce qu'il contient ne compte plus comme copie. Choisissez-en un autre.")
        }
        if (item.canAddChildren == false) {
            return problem("Votre compte n'a pas le droit d'ajouter des fichiers dans « ${item.name} ».")
        }
        store.update {
            val base = if (it.email == email) it else DriveSettings(file = it.file)
            val sameFolder = base.folder?.id == item.id
            base.choosing(item.toFolder()).copy(
                email = email,
                consentAtMs = now,
                testFolder = base.testFolder.takeIf { sameFolder },
                foldersAccepted = if (sameFolder) base.foldersAccepted else Check(),
                inSharedDrive = if (sameFolder) base.inSharedDrive else Check(),
                lastsSevenDays = Check(),
                // Le dossier de l'année passée reste à portée de main.
            ).let { next -> base.folder?.takeIf { !sameFolder }?.let(next::withRecent) ?: next }
        }
        return ActionMessage("Connecté. Dossier choisi : « ${item.name} ».", isError = false)
    }

    /** Points 1 et 2 : créer un dossier d'intervention, un sous-dossier, et un petit fichier dans chacun. */
    internal fun testFolder(context: Context) = act("Création du dossier de test...") {
        val store = DriveSettingsStore.get(context)
        val folder = store.settings.value.folder ?: return@act problem("Choisissez d'abord le dossier de l'année.")
        val auth = GoogleAuth(context)
        val client = newClient(auth)
        try {
            val items = mutableListOf<DriveItem>()
            val essay = client.createFolder(folder.id, "${LocalDate.now()} Essai appli - À supprimer")
            items += essay
            store.update { it.copy(testFolder = essay.toFolder()) }
            val inner = client.createFolder(essay.id, "Sous-dossier d'essai")
            items += inner
            for (parent in listOf(essay, inner)) {
                mutableBusy.value = "Envoi d'un petit fichier d'essai..."
                items += client.getItem(sendSmallFile(auth, parent.id))
            }
            val ok = Check(CheckStatus.OK, "Dossier, sous-dossier et deux petits fichiers créés, empreintes identiques.")
            val shared = folder.driveId != null && items.all { it.driveId == folder.driveId }
            store.update {
                it.copy(
                    foldersAccepted = ok,
                    inSharedDrive = if (shared) {
                        Check(CheckStatus.OK, "Tout a été créé dans le Drive partagé.")
                    } else {
                        Check(CheckStatus.FAILED, "Ce dossier n'est pas dans un Drive partagé.")
                    },
                )
            }
            ActionMessage("Dossier de test créé : « ${essay.name} ».", isError = false)
        } catch (e: IOException) {
            val reason = explain(e)
            // Une panne passagère ne prouve rien contre le dossier.
            val temporary = e !is DriveException || e.kind == DriveErrorKind.TEMPORARY
            if (!temporary) {
                val failed = Check(CheckStatus.FAILED, reason)
                store.update {
                    it.copy(
                        foldersAccepted = failed,
                        inSharedDrive = if (folder.driveId != null) failed
                        else Check(CheckStatus.FAILED, "Ce dossier n'est pas dans un Drive partagé."),
                    )
                }
            }
            problem(reason)
        }
    }

    /** Retourne l'identifiant du fichier créé, ou lève une erreur si son empreinte n'est pas confirmée. */
    private fun sendSmallFile(auth: AccessTokens, parentId: String): String {
        val source = BytesSource(
            "essai-appli.txt", "Essai de l'appli ESAM Sauvegarde, ${Date()}. À supprimer.\n".encodeToByteArray(),
        )
        val memory = object : UploadStateStore {
            var fileId: String? = null
            override fun load(): UploadState? = null
            override fun save(state: UploadState) {
                fileId = state.fileId
            }

            override fun clear() = Unit
        }
        val state = UploadState(
            runId = "", sourceUri = "", name = source.name, mimeType = "text/plain", parentId = parentId,
            startedAtMs = System.currentTimeMillis(),
        )
        val quiet = object : Journal {
            override fun log(event: String, data: Map<String, Any?>) = Unit
        }
        val config = UploadConfig(maxStallMs = 60_000, checksumWaitMs = 120_000)
        val result = DriveUpload(
            source, memory, auth, UploadControl(), { _, _, _ -> }, quiet, config = config,
        ) { http }.run(state)
        if (result.status == UploadStatus.VERIFIED) return checkNotNull(memory.fileId)
        val kind = when (result.status) {
            UploadStatus.STALLED, UploadStatus.SENT_UNVERIFIED -> DriveErrorKind.TEMPORARY
            else -> DriveErrorKind.ACTION_REQUIRED
        }
        throw DriveException(kind, "smallFile", "Fichier d'essai : ${result.message}")
    }

    /** Point 3 : un jeton neuf s'obtient-il encore sans écran, plus de 7 jours après l'accord ? */
    internal fun checkAuthorization(context: Context) = act("Contrôle de l'autorisation...") {
        val store = DriveSettingsStore.get(context)
        val settings = store.settings.value
        val email = settings.email ?: return@act problem("Connectez-vous d'abord à l'étape 1.")
        val consentAt = settings.consentAtMs
            ?: return@act problem("La date de votre accord n'est pas connue. Refaites l'étape 1.")
        val ageMs = System.currentTimeMillis() - consentAt
        val age = "${TimeUnit.MILLISECONDS.toDays(ageMs)} jour(s) après l'accord"
        try {
            val auth = GoogleAuth(context)
            val fresh = auth.renew()
            val account = newClient(auth).about().email
            when {
                account != email -> {
                    val text = "Google a répondu pour un autre compte. Reconnectez-vous."
                    store.update { it.copy(lastsSevenDays = Check(CheckStatus.FAILED, text)) }
                    problem(text)
                }
                !fresh -> problem("Google a redonné le même jeton. Réessayez dans une heure.")
                ageMs > SEVEN_DAYS_MS -> {
                    store.update {
                        it.copy(lastsSevenDays = Check(CheckStatus.OK, "Jeton obtenu sans écran, $age."))
                    }
                    ActionMessage("L'autorisation tient plus de 7 jours.", isError = false)
                }
                else -> {
                    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(consentAt + SEVEN_DAYS_MS))
                    val text = "Autorisation valable, $age. Vérifiez de nouveau après le $date."
                    store.update { it.copy(lastsSevenDays = Check(CheckStatus.TODO, text)) }
                    ActionMessage(text, isError = false)
                }
            }
        } catch (e: DriveException) {
            if (e.kind != DriveErrorKind.TEMPORARY) {
                store.update {
                    it.copy(lastsSevenDays = Check(CheckStatus.FAILED, "Refus $age. ${e.userMessage}"))
                }
            }
            problem(e.userMessage)
        }
    }

    internal fun chooseFile(context: Context, uri: Uri) = act("Lecture du fichier choisi...") {
        val volume = if (uri.authority == VolumeRules.STORAGE_AUTHORITY) {
            DocumentsContract.getDocumentId(uri).substringBefore(':').lowercase()
        } else {
            "primary"
        }
        if (volume == "primary" || volume == "home") {
            return@act problem("Ce fichier n'est pas sur le SSD. L'essai doit se faire avec un fichier du SSD.")
        }
        val supports = CopyMemory(context)
        if (volume.equals(supports.card?.volumeId(), ignoreCase = true)) {
            return@act problem("Ce fichier est sur la carte, pas sur le SSD. Choisissez sa copie sur le SSD.")
        }
        val ssd = supports.ssd?.volumeId()
        if (ssd != null && !volume.equals(ssd, ignoreCase = true)) {
            return@act problem("Ce fichier n'est pas sur le SSD choisi dans l'essai B. Choisissez un fichier de ce SSD.")
        }
        // Lecture seule : aucune permission d'écriture n'est demandée ni conservée.
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val source = DocumentSource(context, uri)
        if (source.name.endsWith(TEMPORARY_SUFFIX, ignoreCase = true)) {
            return@act problem("Ce fichier est une copie incomplète. Choisissez un fichier terminé.")
        }
        val file = ChosenFile(uri.toString(), source.name, source.mimeType, source.open().use { it.size })
        DriveSettingsStore.get(context).update { it.copy(file = file) }
        null
    }

    /** Contrôle l'autorisation et le dossier, puis confie l'envoi à Android. */
    internal fun startUpload(context: Context, allowMobileData: Boolean, slow: Boolean) =
        act("Contrôle avant l'envoi...") {
            if (UploadJobService.isBusy(context)) return@act busyUpload()
            val states = UploadStateFile.get(context)
            if (states.load() != null) return@act problem("Reprenez ou oubliez d'abord l'envoi interrompu.")
            val settings = DriveSettingsStore.get(context).settings.value
            val file = settings.file ?: return@act problem("Choisissez d'abord un fichier du SSD.")
            val folder = settings.testFolder ?: return@act problem("Créez d'abord le dossier de test à l'étape 2.")
            checkTarget(context, folder.id)?.let { return@act it }
            states.save(
                UploadState(
                    runId = "",
                    sourceUri = file.uri,
                    name = file.name,
                    mimeType = file.mimeType,
                    parentId = folder.id,
                    startedAtMs = System.currentTimeMillis(),
                    minDurationMs = if (slow) SLOW_DURATION_MS else 0,
                    allowMobileData = allowMobileData,
                    size = file.size,
                ),
            )
            schedule(context).also { if (it.isError) states.clear() }
        }

    internal fun resumeUpload(context: Context, allowMobileData: Boolean) = act("Contrôle avant la reprise...") {
        if (UploadJobService.isBusy(context)) return@act busyUpload()
        val states = UploadStateFile.get(context)
        val state = states.load() ?: return@act problem("Aucun envoi à reprendre.")
        checkTarget(context, state.parentId)?.let { return@act it }
        states.save(state.copy(allowMobileData = allowMobileData))
        schedule(context)
    }

    /** Détecte une autorisation expirée ou un dossier perdu avant de lancer des heures d'envoi. */
    private fun checkTarget(context: Context, folderId: String): ActionMessage? {
        val folder = newClient(GoogleAuth(context)).getItem(folderId)
        return if (folder.trashed) problem("Le dossier de test est dans la corbeille. Recréez-le à l'étape 2.") else null
    }

    private fun schedule(context: Context): ActionMessage =
        if (UploadJobService.schedule(context)) {
            ActionMessage("Envoi lancé. Vous pouvez verrouiller le téléphone.", isError = false)
        } else {
            problem("Android a refusé de lancer l'envoi. Gardez l'appli ouverte à l'écran et réessayez.")
        }

    private fun act(label: String, action: suspend () -> ActionMessage?) {
        if (!turn.tryLock()) return
        mutableBusy.value = label
        mutableMessage.value = null
        scope.launch {
            try {
                mutableMessage.value = action()
            } catch (e: IOException) {
                mutableMessage.value = problem(explain(e))
            } catch (e: RuntimeException) {
                mutableMessage.value = problem("Action impossible (${e.javaClass.simpleName}). Réessayez.")
            } finally {
                mutableBusy.value = null
                turn.unlock()
            }
        }
    }

    private fun explain(error: IOException) = when (error) {
        is DriveException -> error.userMessage
        is StorageException -> "Lecture du SSD impossible. Vérifiez qu'il est branché, puis choisissez le fichier à nouveau."
        else -> "Pas de réponse. Vérifiez la connexion Internet, puis réessayez."
    }

    private fun newClient(tokens: AccessTokens) = DriveClient(tokens) { http }
    private fun problem(text: String) = ActionMessage(text, isError = true)
    private fun busyUpload() = problem("Un envoi est déjà en cours ou en attente.")
    private fun DriveItem.toFolder() = DriveFolder(id, name, driveId)

    private val SEVEN_DAYS_MS = TimeUnit.DAYS.toMillis(7)
    private val SLOW_DURATION_MS = TimeUnit.HOURS.toMillis(2)
}
