package fr.julok.esamsauvegarde.core.naming

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * Dates « AAAA-MM-JJ », toujours en heure locale : celles du terrain (prise de vue, nom des
 * dossiers) sont locales. Aucune fonction ne lit l'heure du téléphone.
 */

/** Date absente, mal écrite ou inexistante. [userMessage] est affiché tel quel. */
class InvalidDateException(detail: String) : IllegalArgumentException("Date invalide : $detail") {
    val userMessage: String get() = "La date saisie est incorrecte. Saisissez-la sous la forme 2026-10-18."
}

private val ISO_DATE = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})")

/** Années acceptées, comme dans l'appli web. */
private val YEARS = 100..9999

/** Date AAAA-MM-JJ, ou null si elle est mal écrite ou n'existe pas (2026-02-30). */
fun isoDateOrNull(text: String): LocalDate? {
    val (year, month, day) = ISO_DATE.matchEntire(text)?.destructured ?: return null
    return dateOf(year.toInt(), month.toInt(), day.toInt())
}

/** Date AAAA-MM-JJ. Lève [InvalidDateException] si elle est mal écrite ou n'existe pas. */
fun parseIsoDate(text: String): LocalDate = isoDateOrNull(text) ?: throw InvalidDateException(text)

/** Écrit la date sous la forme AAAA-MM-JJ. */
fun isoDate(date: LocalDate): String {
    if (date.year !in YEARS) throw InvalidDateException(date.toString())
    return date.toString()
}

/** Date locale d'un instant en millisecondes. */
fun localDateOf(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

/** Date faite de ces composantes, ou null si elle n'existe pas. */
internal fun dateOf(year: Int, month: Int, day: Int): LocalDate? {
    if (year !in YEARS) return null
    return try {
        LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
        null
    }
}

/** Nombre de jours de [from] à [to], positif si [to] est après. */
internal fun daysBetween(from: LocalDate, to: LocalDate): Long = ChronoUnit.DAYS.between(from, to)
