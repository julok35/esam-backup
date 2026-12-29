/* Cadre de chaque écran : titre en haut, contenu qui défile, action principale fixe en bas, sous le pouce. */
package fr.julok.esamsauvegarde.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.julok.esamsauvegarde.R

/** Ouvre les réglages. Null là où ils n'ont pas de sens. */
internal val LocalOpenSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Ouvre le rangement du Drive. */
internal val LocalOpenDesk = staticCompositionLocalOf<() -> Unit> { {} }

/** Au-delà, les lignes deviennent trop longues à lire, téléphone couché. */
private val CONTENT_WIDTH = 640.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScreenFrame(
    title: String,
    onBack: (() -> Unit)? = null,
    action: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    val openSettings = LocalOpenSettings.current
    TopAppBar(
        title = {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        navigationIcon = { if (onBack != null) IconButton(onBack) { Ico(R.drawable.ic_arrow_back, "Retour") } },
        actions = {
            if (onBack == null && openSettings != null) IconButton(openSettings) { Ico(R.drawable.ic_settings, "Réglages") }
        },
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = EsamColors.background),
    )
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { content() }
    if (action != null) {
        Surface(color = EsamColors.surface) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = action,
                )
            }
        }
    }
}

/** Contenu court, d'un seul tenant. */
@Composable
internal fun ScrollBody(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(
        Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Longue liste : seules les lignes visibles sont construites. */
@Composable
internal fun ListBody(state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.widthIn(max = CONTENT_WIDTH).fillMaxSize(), state,
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)
