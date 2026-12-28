package fr.julok.esamsauvegarde.core.naming

import java.text.Normalizer

/*
 * Traitement des textes identique à celui de JavaScript, pour que l'appli web et l'appli Android
 * donnent les mêmes noms, le même index et les mêmes identifiants de carte.
 *
 * Les classes `\s`, `\d` et `\b` sont évitées dans les expressions régulières : leur sens change
 * entre JavaScript, Java et Android.
 */

/** Espaces au sens de JavaScript (`\s`, `trim`), à placer entre crochets dans une expression régulière. */
internal const val SPACES = "\\t\\n\\u000b\\f\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"

internal fun Char.isWebSpace(): Boolean = when (this) {
    in '\t'..'\r', ' ', '\u00a0', '\u1680', in '\u2000'..'\u200a', '\u2028', '\u2029', '\u202f', '\u205f', '\u3000', '\ufeff' -> true
    else -> false
}

internal fun String.trimWeb(): String = trim { it.isWebSpace() }

/** Forme Unicode composée : les accents saisis sur iPhone arrivent décomposés. */
internal fun String.toNfc(): String = Normalizer.normalize(this, Normalizer.Form.NFC)

/** Longueur en caractères entiers : un emoji compte pour un. */
internal fun String.codePointLength(): Int = codePointCount(0, length)

/** Minuscules pour A à Z seulement, comme l'option `i` des expressions régulières de JavaScript sur du texte simple. */
internal fun String.lowercaseAscii(): String =
    if (none { it in 'A'..'Z' }) this else buildString(length) { for (c in this@lowercaseAscii) append(if (c in 'A'..'Z') c + 32 else c) }

/** Ajoute [text] entre guillemets, avec les mêmes échappements que `JSON.stringify`. */
internal fun StringBuilder.appendJsonString(text: String): StringBuilder {
    append('"')
    for ((i, c) in text.withIndex()) {
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\b' -> append("\\b")
            c == '\u000c' -> append("\\f")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' || text.isLoneSurrogate(i) -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
    }
    return append('"')
}

private fun String.isLoneSurrogate(i: Int): Boolean = when {
    this[i].isHighSurrogate() -> getOrNull(i + 1)?.isLowSurrogate() != true
    this[i].isLowSurrogate() -> getOrNull(i - 1)?.isHighSurrogate() != true
    else -> false
}
