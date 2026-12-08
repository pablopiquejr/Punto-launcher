package com.tinta.launcher

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout

/** Renombrar una app y ponerle etiquetas para encontrarla mejor en el buscador. */
object AppEdit {
    private fun field(a: Activity, text: String, hint: String) = EditText(a).apply {
        setText(text); this.hint = I18n.tr(hint); setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setSelection(text.length)
    }

    private fun wrap(a: Activity, e: EditText) = FrameLayout(a).apply {
        val p = (22 * a.resources.displayMetrics.density).toInt()
        setPadding(p, p / 3, p, 0); addView(e)
    }

    fun rename(a: Activity, isLight: Boolean, app: App, done: () -> Unit) {
        val cfg = Config(a)
        val e = field(a, cfg.names[app.key] ?: "", app.orig)
        Dialogs.builder(a, isLight).setTitle("Renombrar ${app.orig}")
            .setMessage("El nombre que verás en Punto. Al buscar, el nombre original también sigue funcionando. Déjalo vacío para volver a «${app.orig}».")
            .setView(wrap(a, e))
            .setPositiveButton("Guardar") { _, _ ->
                cfg.names = cfg.names - app.key + (app.key to e.text.toString().trim()); done()
            }
            .setNeutralButton("Original") { _, _ -> cfg.names = cfg.names - app.key; done() }
            .setNegativeButton("Cancelar", null).show()
    }

    fun tags(a: Activity, isLight: Boolean, app: App, done: () -> Unit) {
        val cfg = Config(a)
        val e = field(a, cfg.tags[app.key] ?: "", "p. ej. banco, dinero, nómina")
        Dialogs.builder(a, isLight).setTitle("Etiquetas de ${app.label}")
            .setMessage("Palabras con las que quieres encontrar esta app al buscar, separadas por comas.")
            .setView(wrap(a, e))
            .setPositiveButton("Guardar") { _, _ ->
                cfg.tags = cfg.tags - app.key + (app.key to e.text.toString().trim().trim(',')); done()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    /** Menú con las dos opciones (desde Ajustes). */
    fun menu(a: Activity, isLight: Boolean, app: App, done: () -> Unit) {
        val tags = Config(a).tags[app.key].orEmpty()
        val items = arrayOf("Renombrar (ahora: ${app.label})", "Etiquetas para buscar" + if (tags.isNotEmpty()) " ($tags)" else "")
        Dialogs.builder(a, isLight).setTitle(app.orig)
            .setItems(items) { _, w -> if (w == 0) rename(a, isLight, app, done) else tags(a, isLight, app, done) }
            .setNegativeButton("Cancelar", null).show()
    }
}
