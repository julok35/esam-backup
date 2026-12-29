// Ordre de copie d'une carte : par quels fichiers commencer. Rien n'est jamais laissé de côté.
package fr.julok.esamsauvegarde.core.backup

import java.util.Locale

enum class MediaType { VIDEO, PHOTO }

/** Caméra d'un drone DJI, donnée par une lettre dans le nom du fichier. */
enum class Sensor(val letter: Char) { SCREEN('S'), THERMAL('T'), ZOOM('Z'), WIDE('W') }

private val VIDEOS = setOf("mp4", "mov", "m4v", "avi", "mkv", "mts", "m2ts", "insv", "360")
private val PHOTOS = setOf(
    "jpg", "jpeg", "rjpeg", "dng", "heic", "heif", "png", "tif", "tiff", "insp", "arw", "cr2", "cr3", "gpr", "nef", "orf", "raf", "rw2",
)

/** « DJI_20261018140321_0012_T.MP4 », « DJI_0012_T.JPG », ou avec un nom de point de passage après la lettre. */
private val DJI_SENSOR = Regex("DJI_(?:\\d{14}_|\\d{8}_)?\\d{4}_([STZW])(?:[_.].*)?", RegexOption.IGNORE_CASE)

/** Null pour un fichier annexe. Un « .SRT » suit sa vidéo : il ne sert à rien sans elle. */
fun mediaTypeOf(name: String): MediaType? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    in VIDEOS, "srt" -> MediaType.VIDEO
    in PHOTOS -> MediaType.PHOTO
    else -> null
}

/** Null si le nom ne dit pas quelle caméra a filmé. */
fun sensorOf(name: String): Sensor? = DJI_SENSOR.matchEntire(name)?.let { match ->
    Sensor.entries.first { it.letter == match.groupValues[1].single().uppercaseChar() }
}

/**
 * Par quoi commencer. Les fichiers prioritaires passent d'abord, puis tout le reste. Type et caméra se
 * combinent : « vidéo » et « thermique » donnent les vidéos thermiques. Un ensemble vide ne trie pas.
 */
data class CopyOrder(
    /** Du plus récent au plus ancien, au lieu de l'inverse. */
    val newestFirst: Boolean = false,
    val types: Set<MediaType> = emptySet(),
    val sensors: Set<Sensor> = emptySet(),
) {
    val hasPriority: Boolean get() = types.isNotEmpty() || sensors.isNotEmpty()

    fun isFirst(name: String): Boolean = hasPriority &&
        (types.isEmpty() || mediaTypeOf(name) in types) && (sensors.isEmpty() || sensorOf(name) in sensors)

    /**
     * À date égale, l'ordre de [files] est gardé. Un fichier sans date passe après les autres de son groupe :
     * on ne sait pas s'il est récent.
     */
    fun <T> sort(files: Iterable<T>, name: (T) -> String, mtime: (T) -> Long): List<T> = files.sortedWith(
        compareBy<T> { !isFirst(name(it)) }.thenBy { mtime(it) <= 0 }.thenBy { if (newestFirst) -mtime(it) else mtime(it) },
    )

    /** Sans les choix qui ne correspondent à aucun de ces fichiers, et que l'écran ne montre donc pas. */
    fun limitedTo(names: Collection<String>) = copy(
        types = types intersect names.mapNotNull(::mediaTypeOf).toSet(),
        sensors = sensors intersect names.mapNotNull(::sensorOf).toSet(),
    )

    fun toggle(type: MediaType) = copy(types = if (type in types) types - type else types + type)
    fun toggle(sensor: Sensor) = copy(sensors = if (sensor in sensors) sensors - sensor else sensors + sensor)

    /** Forme enregistrée, relue par [parse]. */
    fun toText(): String =
        (listOfNotNull(NEWEST.takeIf { newestFirst }) + types.map { it.name } + sensors.map { it.name }).sorted().joinToString(",")

    companion object {
        private const val NEWEST = "NEWEST"

        /** Un mot inconnu est ignoré : au pire, l'ordre habituel. */
        fun parse(text: String): CopyOrder {
            val words = text.split(',').toSet()
            return CopyOrder(
                NEWEST in words, MediaType.entries.filterTo(HashSet()) { it.name in words }, Sensor.entries.filterTo(HashSet()) { it.name in words },
            )
        }
    }
}
