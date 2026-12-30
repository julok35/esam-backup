package fr.julok.esamsauvegarde

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShadowPermissionsTest {
    @Test
    fun `autorisation ajoutee pendant une lecture, la lecture continue sur sa copie`() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        fun add(name: String) = resolver.takePersistableUriPermission(Uri.parse("content://essai/$name"), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        listOf("a", "b").forEach(::add)
        assertEquals(2, resolver.persistedUriPermissions.count { add("pendant-${it.uri.lastPathSegment}"); true })
        assertEquals(4, resolver.persistedUriPermissions.size)
    }
}
