package fr.julok.esamsauvegarde.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CopyOrderTest {
    private val wide = "DJI_20261018140321_0012_W.MP4"
    private val thermal = "DJI_20261018140321_0012_T.MP4"
    private val thermalNotes = "DJI_20261018140321_0012_T.SRT"
    private val photo = "DJI_20261018150000_0013_T.JPG"
    private val zoomPhoto = "DJI_20261018150100_0014_Z.JPG"
    private val other = "GX010042.MP4"

    /** Du plus ancien au plus récent. */
    private val card = listOf(wide, thermal, thermalNotes, photo, zoomPhoto, other).mapIndexed { i, name -> name to 1_000L + i }

    private fun CopyOrder.names(files: List<Pair<String, Long>> = card) = sort(files, { it.first }, { it.second }).map { it.first }

    @Test
    fun `camera lue dans le nom DJI`() {
        assertEquals(Sensor.WIDE, sensorOf(wide))
        assertEquals(Sensor.THERMAL, sensorOf(thermalNotes))
        assertEquals(Sensor.SCREEN, sensorOf("dji_20261018140321_0012_s.mp4"))
        assertEquals(Sensor.ZOOM, sensorOf("DJI_0012_Z.JPG"))
        assertEquals(Sensor.ZOOM, sensorOf("DJI_20261018140321_0012_Z_Crete.JPG"))
        listOf("DJI_0012.JPG", "DJI_20261018140321_0012_V.JPG", "IMG_0012_T.JPG", "DJI_20261018140321_0012_TEST.MP4", other)
            .forEach { assertNull(it, sensorOf(it)) }
    }

    @Test
    fun `type lu dans l'extension, le SRT suit sa video`() {
        assertEquals(MediaType.VIDEO, mediaTypeOf(thermal))
        assertEquals(MediaType.VIDEO, mediaTypeOf(thermalNotes))
        assertEquals(MediaType.PHOTO, mediaTypeOf("a.dng"))
        listOf("DJI_0012.LRF", "notes.txt", "sans extension").forEach { assertNull(it, mediaTypeOf(it)) }
    }

    @Test
    fun `sans choix, du plus ancien au plus recent`() = assertEquals(card.map { it.first }, CopyOrder().names())

    @Test
    fun `plus recents d'abord`() = assertEquals(card.map { it.first }.reversed(), CopyOrder(newestFirst = true).names())

    @Test
    fun `type et camera se combinent, le reste suit sans rien perdre`() {
        val order = CopyOrder(types = setOf(MediaType.VIDEO), sensors = setOf(Sensor.THERMAL))
        assertEquals(listOf(thermal, thermalNotes, wide, photo, zoomPhoto, other), order.names())
        assertEquals(
            listOf(zoomPhoto, photo, other, thermalNotes, thermal, wide),
            CopyOrder(newestFirst = true, types = setOf(MediaType.PHOTO)).names(),
        )
        assertEquals(
            listOf(wide, zoomPhoto, thermal, thermalNotes, photo, other),
            CopyOrder(sensors = setOf(Sensor.WIDE, Sensor.ZOOM)).names(),
        )
    }

    @Test
    fun `fichier sans date en dernier dans son groupe, ordre d'origine a date egale`() {
        val files = listOf("sans.MP4" to 0L, "b.MP4" to 5L, "a.MP4" to 5L, "c.MP4" to 9L)
        assertEquals(listOf("b.MP4", "a.MP4", "c.MP4", "sans.MP4"), CopyOrder().names(files))
        assertEquals(listOf("c.MP4", "b.MP4", "a.MP4", "sans.MP4"), CopyOrder(newestFirst = true).names(files))
    }

    @Test
    fun `un choix absent de la carte est ecarte`() {
        val order = CopyOrder(types = setOf(MediaType.PHOTO), sensors = setOf(Sensor.SCREEN))
        assertEquals(CopyOrder(types = setOf(MediaType.PHOTO)), order.limitedTo(card.map { it.first }))
    }

    @Test
    fun `enregistre et relu a l'identique`() {
        val order = CopyOrder(true, setOf(MediaType.PHOTO), setOf(Sensor.THERMAL, Sensor.ZOOM))
        for (each in listOf(CopyOrder(), order)) assertEquals(each, CopyOrder.parse(each.toText()))
        assertEquals(CopyOrder(), CopyOrder.parse("autre chose"))
    }
}
