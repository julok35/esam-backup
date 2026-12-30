// Vocabulaire commun : les trois supports, et ce que l'appli sait d'un fichier sur chacun d'eux.
package fr.julok.esamsauvegarde.core.presence

/** Les trois supports, dans l'ordre où passe un fichier. */
enum class Place(
    val label: String,
    /** À côté d'un voyant, où la place manque. */
    val shortLabel: String = label,
) {
    CARD("Carte"),
    SSD("Disque dur", "Disque"),
    DRIVE("Cloud"),
}

/** Voyant d'un fichier sur un support. */
enum class Signal {
    /** Présent, et contenu prouvé identique à l'original. */
    CONFORM,

    /** Pas là, et rien ne l'y attendait encore : ni une copie qui existe, ni une copie perdue. */
    NOT_YET,

    /** Pas là, alors qu'il devrait y être. */
    ABSENT,

    /** Copie ou envoi en cours vers ce support. */
    TRANSFERRING,

    /** Transfert terminé, comparaison des empreintes en cours. */
    CHECKING,

    /** Présent, mais rien ne prouve que le contenu est identique. */
    UNPROVEN,

    /** Présent, mais ce n'est plus la copie contrôlée. */
    DIFFERENT,

    /** Support débranché ou Drive injoignable : ni présence ni absence ne peuvent être affirmées. */
    UNKNOWN,
}

data class Presence(val signal: Signal, /** Phrase affichée telle quelle. */ val detail: String)

/** Fichier vu en parcourant un support. */
data class SeenFile(
    val place: Place,
    /** Distingue ce fichier dans son dossier. SSD : adresse complète. Drive : identifiant. Jamais affiché. */
    val key: String,
    val name: String,
    val size: Long,
    /** Date de modification, en millisecondes, si le support la donne. */
    val mtime: Long? = null,
    /** Carte : chemin depuis sa racine. SSD : chemin depuis le dossier ESAM, ou null en dehors. */
    val path: String? = null,
    /** Empreinte donnée par Drive. */
    val sha256: String? = null,
    /** Nombre de morceaux d'une vidéo découpée par l'appli web. */
    val parts: Int = 1,
) {
    override fun toString() = "SeenFile($place, taille=$size)"
}

enum class Tint { GREEN, RED, ORANGE, GREY }

/** Couleur d'un voyant à un instant donné. [strength] : de 0, éteint, à 1. */
data class Lamp(val tint: Tint, val strength: Float = 1f)

/** Durée d'un clignotement complet : lent, pour rester lisible et sans danger. */
const val BLINK_MS = 1_800

private const val DIMMEST = 0.15f

/**
 * [phase] : avancement du clignotement, de 0 à 1. Si le téléphone a coupé les animations, il reste
 * figé à un bout : le voyant doit alors être orange, jamais vert.
 */
fun lamp(signal: Signal, phase: Float): Lamp = when (signal) {
    Signal.CONFORM -> Lamp(Tint.GREEN)
    Signal.ABSENT, Signal.DIFFERENT -> Lamp(Tint.RED)
    Signal.UNPROVEN -> Lamp(Tint.ORANGE)
    Signal.UNKNOWN, Signal.NOT_YET -> Lamp(Tint.GREY)
    Signal.TRANSFERRING -> Lamp(Tint.ORANGE, DIMMEST + (1 - DIMMEST) * kotlin.math.abs(2 * phase - 1))
    Signal.CHECKING -> Lamp(if (phase in 0.25f..0.75f) Tint.GREEN else Tint.ORANGE)
}

val Signal.isMoving: Boolean get() = this == Signal.TRANSFERRING || this == Signal.CHECKING
