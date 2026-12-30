// Signes des voyants, dessinés d'un même trait sur une grille de 24.
package fr.julok.esamsauvegarde.files

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

private const val GRID = 24f
private val Line = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal enum class Sign(data: String) {
    CHECK("M7.5 12.4l3.1 3.1 6-6.6"),
    CROSS("M8.5 8.5l7 7M15.5 8.5l-7 7"),
    UP("M12 17V7.4M8 11.2l4-4 4 4"),
    MAGNIFIER("M10.9 7a3.9 3.9 0 1 0 0 7.8a3.9 3.9 0 1 0 0-7.8M13.8 13.8l3 3"),
    ALERT("M12 6.8v5.8M12 16.8h.01"),
    /** Trois points, comme une suite qui vient : ni la coche ni la croix, et pas le « ? » d'un support non lu. */
    DOTS("M6.9 12a.5.5 0 1 0 1 0a.5.5 0 1 0-1 0M11.5 12a.5.5 0 1 0 1 0a.5.5 0 1 0-1 0M16.1 12a.5.5 0 1 0 1 0a.5.5 0 1 0-1 0"),
    QUESTION("M9.4 9.4a2.6 2.6 0 1 1 3.8 2.3c-.8.4-1.2.9-1.2 1.7M12 17h.01"),
    ;

    private val path by lazy { PathParser().parsePathString(data).toPath() }

    fun draw(scope: DrawScope, color: Color) = with(scope) {
        scale(size.minDimension / GRID, pivot = Offset.Zero) { drawPath(path, color, style = Line) }
    }
}
