// Android rend une copie de ses autorisations ; le simulateur prêtait sa liste, qu'un essai modifie pendant que l'appli la lit.
package fr.julok.esamsauvegarde

import android.content.ContentResolver
import android.content.UriPermission
import android.net.Uri
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver

/** Posé sur tous les essais par `robolectric.properties`. */
@Implements(ContentResolver::class)
class ShadowPermissions : ShadowContentResolver() {
    @Implementation
    public override fun getPersistedUriPermissions(): List<UriPermission> = synchronized(LOCK) { super.getPersistedUriPermissions().toList() }

    @Implementation
    public override fun takePersistableUriPermission(uri: Uri, flags: Int) = synchronized(LOCK) { super.takePersistableUriPermission(uri, flags) }

    @Implementation
    public override fun releasePersistableUriPermission(uri: Uri, flags: Int) = synchronized(LOCK) { super.releasePersistableUriPermission(uri, flags) }

    private companion object {
        val LOCK = Any()
    }
}
