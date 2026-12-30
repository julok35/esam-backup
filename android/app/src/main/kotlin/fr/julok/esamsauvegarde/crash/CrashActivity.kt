package fr.julok.esamsauvegarde.crash

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.julok.esamsauvegarde.MainActivity

/**
 * Écran de panne. Volontairement sans Compose ni rien d'autre de l'appli, et dans un processus à part : il doit
 * s'ouvrir même quand l'appli ne démarre plus.
 */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = CrashReport.pending(this) ?: return reopen()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        column.addView(text("L'appli s'est arrêtée", 24f, bold = true))
        column.addView(text("Rien n'a été effacé. Copiez ce rapport et envoyez-le à la personne qui s'occupe de l'appli.", 16f), spaced(8))
        column.addView(
            button("Copier le rapport") {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Rapport de panne", report))
            },
            spaced(24),
        )
        column.addView(button("Rouvrir l'appli") { reopen() }, spaced(8))
        // Pas sélectionnable : un texte sélectionnable prend la main, et l'écran s'ouvrirait sur lui, boutons hors de vue.
        column.addView(text(report, 12f).apply { typeface = Typeface.MONOSPACE }, spaced(24))
        val scroll = ScrollView(this).apply {
            addView(column)
            // Android dessine derrière ses barres : le texte commence et finit entre elles.
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)
    }

    /** Le rapport est lu : l'appli peut retenter sa chance. Si elle s'arrête encore, cet écran revient. */
    private fun reopen() {
        CrashReport.clear(this)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun text(content: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        minimumHeight = dp(56)
        minHeight = dp(56)
        setOnClickListener { onClick() }
    }

    private fun spaced(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
