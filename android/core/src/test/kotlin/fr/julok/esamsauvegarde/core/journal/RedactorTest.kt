package fr.julok.esamsauvegarde.core.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Toutes les valeurs sont inventées. */
class RedactorTest {
    private fun assertHidden(secret: String, text: String) {
        val result = Redactor.text(text)
        assertFalse("« $secret » reste visible dans : $result", result.contains(secret))
    }

    @Test
    fun `adresses mail`() {
        assertHidden("prenom.nom", "Compte prenom.nom+test@exemple.org refusé")
        assertHidden("exemple", "login_hint=prenom%40exemple.org")
        assertEquals("Compte [adresse mail masquée] refusé", Redactor.text("Compte a@exemple.fr refusé"))
    }

    @Test
    fun `jetons`() {
        assertHidden("a0Fake", "jeton ya29.a0Fake-_x.y/z= expiré")
        assertHidden("abc.def", "Authorization: Bearer abc.def")
        assertHidden("abc", "authorization: bearer abc")
        assertHidden("abc", "{\"Authorization\":\"Bearer abc\"}")
    }

    @Test
    fun `session d'envoi`() {
        val uri = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=abcdef&x=1"
        assertEquals("Échec sur [session masquée]", Redactor.text("Échec sur $uri"))
        assertHidden("abcdef", "upload_id=abcdef")
        assertHidden("abcdef", "upload_id%3Dabcdef")
        assertHidden("abcdef", "X-GUploader-UploadID: abcdef")
    }

    @Test
    fun `adresses de documents Android`() {
        assertHidden("1A2B", "Lecture de content://com.android.externalstorage.documents/tree/1A2B-3C4D%3ADCIM impossible")
    }

    @Test
    fun `identifiants Drive`() {
        for (id in listOf("1aBcDeFgHiJkLmNoPqRsTuVwXyZ012345", "0AbCdEfGhIjKlMnO9PVA", "1a-B_c3D-e_F5g-H_i7J-k_L9m-N_o1P-q")) {
            assertHidden(id, "https://drive.google.com/drive/folders/$id")
            assertHidden(id, "File not found: $id.")
        }
    }

    @Test
    fun `empreintes et noms de fichiers restent lisibles`() {
        val sha = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
        for (text in listOf(
            sha, sha.uppercase(), "sha256=$sha",
            "DJI_20261018143022_0001_V.MP4", "DJI_20261018143022_0001_T_point1.JPG", "DJI_0042.MP4",
            "20261018_143022.mp4", "IMG-20261018-WA0001.jpg", "Relecture de contrôle terminée à 14:30",
            "O_DIRECT", "SocketTimeoutException", "2026-10-18 Dolly et Max - Mont Granier",
        )) assertEquals(text, Redactor.text(text))
    }

    @Test
    fun `champs toujours masques`() {
        for (key in listOf("token", "accessToken", "email", "uploadId", "sessionUri", "folderId", "driveId", "parent_ids", "accountName")) {
            assertTrue(key, Redactor.isSecretKey(key))
        }
        for (key in listOf("bytes", "phase", "file", "sha256", "tokenRefreshed", "method", "duration", "session_count")) {
            assertFalse(key, Redactor.isSecretKey(key))
        }
    }
}
