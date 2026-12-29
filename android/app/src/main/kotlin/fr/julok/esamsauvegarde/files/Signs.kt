// Signes et icônes de l'onglet Fichiers, dessinés d'un même trait sur une grille de 24.
package fr.julok.esamsauvegarde.files

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val GRID = 24f
private val Line = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal enum class Sign(data: String) {
    CHECK("M7.5 12.4l3.1 3.1 6-6.6"),
    CROSS("M8.5 8.5l7 7M15.5 8.5l-7 7"),
    UP("M12 17V7.4M8 11.2l4-4 4 4"),
    MAGNIFIER("M10.9 7a3.9 3.9 0 1 0 0 7.8a3.9 3.9 0 1 0 0-7.8M13.8 13.8l3 3"),
    ALERT("M12 6.8v5.8M12 16.8h.01"),
    QUESTION("M9.4 9.4a2.6 2.6 0 1 1 3.8 2.3c-.8.4-1.2.9-1.2 1.7M12 17h.01"),
    BACK("M19 12H5M11 6l-6 6 6 6"),
    NEXT("M9 6l6 6-6 6"),
    MORE("M6 9l6 6 6-6"),
    LESS("M6 15l6-6 6 6"),
    FOLDER("M3 7a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
    ;

    private val path by lazy { PathParser().parsePathString(data).toPath() }

    fun draw(scope: DrawScope, color: Color) = with(scope) {
        scale(size.minDimension / GRID, pivot = Offset.Zero) { drawPath(path, color, style = Line) }
    }
}

/** Purement visuel : le texte voisin, ou le bouton, dit déjà la même chose à TalkBack. */
@Composable
internal fun SignIcon(sign: Sign, color: Color, size: Dp = 24.dp) = Spacer(Modifier.size(size).drawBehind { sign.draw(this, color) })
