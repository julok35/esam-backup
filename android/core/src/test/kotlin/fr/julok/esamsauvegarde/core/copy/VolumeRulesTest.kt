package fr.julok.esamsauvegarde.core.copy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRulesTest {
    private fun picked(id: String, vararg folders: String, authority: String = VolumeRules.STORAGE_AUTHORITY) =
        PickedFolder(authority, id, folders.toList())

    private val card = picked("AAAA-1111:", "DCIM", "MISC")
    private val ssd = picked("BBBB-2222:", "ESAM", "Divers")

    @Test
    fun `choix normaux acceptes`() {
        assertNull(VolumeRules.cardProblem(card, ssd))
        assertNull(VolumeRules.cardProblem(picked("AAAA-1111:DCIM", "DJI_001"), null))
        assertNull(VolumeRules.ssdProblem(ssd, card))
        assertNull(VolumeRules.ssdProblem(picked("BBBB-2222:"), null))
        assertNull(VolumeRules.ssdProblem(picked("BBBB-2222:", "DCIM", "esam"), card))
    }

    @Test
    fun `choix dangereux refuses`() {
        assertNotNull(VolumeRules.ssdProblem(picked("aaaa-1111:"), card))
        assertNotNull(VolumeRules.cardProblem(picked("BBBB-2222:DCIM"), ssd))
        assertNotNull(VolumeRules.cardProblem(ssd, null))
        assertNotNull(VolumeRules.ssdProblem(picked("CCCC-3333:", "dcim"), null))
        assertNotNull(VolumeRules.ssdProblem(picked("BBBB-2222:Divers"), card))
        assertNotNull(VolumeRules.ssdProblem(picked("BBBB-2222:Divers/ESAM"), card))
        assertNotNull(VolumeRules.ssdProblem(picked("AAAA-1111:ESAM"), card))
        assertNotNull(VolumeRules.ssdProblem(picked("primary:"), card))
        assertNotNull(VolumeRules.cardProblem(picked("primary:DCIM"), null))
        assertNotNull(VolumeRules.cardProblem(picked("AAAA-1111:", authority = "com.exemple"), null))
        assertNotNull(VolumeRules.ssdProblem(picked("sans-separateur"), null))
    }

    @Test
    fun `carte sans DCIM refusee comme SSD`() {
        for (folders in listOf(listOf("PRIVATE", "MISC"), listOf("100MEDIA"), listOf("DJI_001"), listOf("101_0001"))) {
            assertNotNull(VolumeRules.ssdProblem(picked("CCCC-3333:", *folders.toTypedArray()), card))
        }
    }

    @Test
    fun `confirmation demandee au moindre doute sur le SSD`() {
        assertNull(VolumeRules.ssdConfirmation(ssd))
        assertNull(VolumeRules.ssdProblem(picked("BBBB-2222:ESAM", "_essais"), card))
        assertNotNull(VolumeRules.ssdConfirmation(picked("BBBB-2222:ESAM", "_essais")))
        assertNotNull(VolumeRules.ssdConfirmation(picked("BBBB-2222:")))
        assertNotNull(VolumeRules.ssdConfirmation(picked("BBBB-2222:", "Photos")))
        assertNotNull(VolumeRules.ssdConfirmation(picked("BBBB-2222:", "ESAM", "DCIM")))
    }

    @Test
    fun `noms compares sans casse ni forme d'accent`() {
        assertTrue(VolumeRules.sameName("Re\u0301sume\u0301.MP4", "R\u00e9sum\u00e9.mp4"))
        assertFalse(VolumeRules.sameName("a.mp4", "b.mp4"))
    }
}
