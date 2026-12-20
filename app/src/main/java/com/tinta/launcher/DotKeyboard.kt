package com.tinta.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

/**
 * Teclado con teclas dibujadas en matriz de puntos.
 * - Mayúsculas: un toque = una letra; doble toque = bloqueo. Se activa solo al empezar frase.
 * - Distribución como Gboard: ?123 para números y símbolos, =\< para más símbolos.
 * - Mantener pulsada una tecla abre sus opciones (fila de arriba: número; vocales: tildes) y se desliza para elegir.
 * - Mantener el espacio = cambiar de teclado.
 * - Mantener borrar = borrado continuo.
 */
class DotKeyboardService : InputMethodService() {
    private var view: KeyboardView? = null
    /** Solo para pruebas: escribir en este campo en vez de en el de la app. */
    internal var icForTest: android.view.inputmethod.InputConnection? = null
    private fun ic() = icForTest ?: currentInputConnection
    private val predictor by lazy { Predictor(java.io.File(filesDir, "teclado.txt"), spanish = !I18n.en) }
    private val handler = Handler(Looper.getMainLooper())

    // ---- corrector ortográfico del sistema (el de Google si está activado): correcciones de cada palabra
    private var spell: android.view.textservice.SpellCheckerSession? = null
    private val spellCache = LinkedHashMap<String, Predictor.Spell>()
    private val spellAsked = HashSet<String>()

    // ---- qué se permite en el campo actual
    private var suggestOn = false
    private var correctOn = false
    private var learnOn = false

    // ---- barra de sugerencias: lo que inserta cada hueco; [literal] = hueco con lo que escribiste tal cual
    private var slotWords = arrayOf("", "", "")
    private var literal = -1
    /** Última corrección automática, para deshacerla con borrar: (lo que escribiste, lo que quedó con el separador). */
    private var lastFix: Pair<String, String>? = null

    // ---- dictado por voz (reconocimiento de voz del sistema, el de Google)
    private var voiceOn = false
    private var recognizer: android.speech.SpeechRecognizer? = null
    private var listening = false
    /** Lo que se pone delante del dictado (un espacio si hace falta) y si empieza con mayúscula. */
    private var voiceLead = ""
    private var voiceCaps = false

    override fun onCreateInputView(): View = KeyboardView(this).also { kv ->
        view = kv
        kv.listener = object : KeyboardView.Listener {
            override fun text(s: String) = commit(s)
            override fun backspace() = delete()
            override fun enter() = doEnter()
            override fun switchIme() {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
            override fun pick(slot: Int) = pickSlot(slot)
            override fun voice() = toggleVoice()
            override fun otherIme() = googleKeyboard()
        }
    }

    /** Todos los emojis: se pasa al teclado de Google (o al anterior); desde él se vuelve con su tecla de cambiar teclado. */
    private fun googleKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        val other = imm?.enabledInputMethodList?.filter { it.packageName != packageName }
        val g = other?.firstOrNull { it.packageName == "com.google.android.inputmethod.latin" } ?: other?.firstOrNull()
        if (g != null && Build.VERSION.SDK_INT >= 28) { switchInputMethod(g.id); return }
        imm?.showInputMethodPicker()
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val kv = view ?: return
        kv.applyTheme()
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        kv.symbols = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
        kv.enterLabel = when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEND -> "↵"
            else -> "↵"
        }
        // sugerencias solo en texto normal: nada en contraseñas, correos, webs, números ni campos que lo piden
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val secret = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val plain = cls == InputType.TYPE_CLASS_TEXT && !secret &&
            variation != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS && variation != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS &&
            variation != InputType.TYPE_TEXT_VARIATION_URI && variation != InputType.TYPE_TEXT_VARIATION_FILTER
        val noSug = (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
        val cfg = Config(this)
        suggestOn = plain && !noSug && cfg.kbSuggest
        correctOn = suggestOn && cfg.kbAutocorrect
        learnOn = suggestOn && (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0
        voiceOn = cls == InputType.TYPE_CLASS_TEXT && !secret && cfg.kbVoice
        kv.mic = voiceOn
        kv.strip = suggestOn || voiceOn
        lastFix = null
        if (suggestOn && spell == null) openSpell()
        updateShift()
        refresh()
    }

    override fun onFinishInput() { stopVoice(); super.onFinishInput(); predictor.save() }
    override fun onFinishInputView(finishingInput: Boolean) { stopVoice(); super.onFinishInputView(finishingInput) }
    override fun onDestroy() {
        predictor.save(); spell?.close(); spell = null
        recognizer?.destroy(); recognizer = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ dictado por voz
    private fun toggleVoice() { if (listening) stopVoice() else startVoice() }

    private fun startVoice() {
        if (!voiceOn) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // un teclado no puede pedir permisos: lo pide una pantallita de Punto y se vuelve
            try {
                startActivity(android.content.Intent(this, VoicePermissionActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
            return
        }
        val ic = ic() ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        voiceLead = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val type = currentInputEditorInfo?.inputType ?: 0
        voiceCaps = type != 0 && ic.getCursorCapsMode(type) != 0
        // varios intentos: el último que funcionó, el reconocedor de Google, los demás del móvil y el del sistema;
        // cada uno con el idioma de Punto y, si se queja del idioma, con el del móvil
        val lang = if (I18n.en) "en-US" else "es-ES"
        val services = voiceServices()
        val order = (listOfNotNull(services.firstOrNull { it.flattenToString() == Config(this).prefs.getString("kbVoiceSvc", null) }) + services).distinct()
        voiceTries = ArrayList<Pair<android.content.ComponentName?, String?>>().apply {
            for (c in order) { add(c to lang); add(c to null) }
            add(null to lang); add(null to null)
        }
        if (order.isEmpty() && !android.speech.SpeechRecognizer.isRecognitionAvailable(this)) { voiceIme(); return }
        listen(0)
    }

    /** Intentos que quedan para el dictado (servicio, idioma). */
    private var voiceTries: List<Pair<android.content.ComponentName?, String?>> = emptyList()
    private var voiceHeard = false

    /** Servicios de reconocimiento de voz del móvil, el de Google primero. */
    private fun voiceServices(): List<android.content.ComponentName> = try {
        packageManager.queryIntentServices(android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0)
            .map { android.content.ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .sortedBy { when (it.packageName) { "com.google.android.googlequicksearchbox" -> 0; "com.google.android.tts" -> 1; else -> 2 } }
    } catch (_: Exception) { emptyList() }

    private fun listen(n: Int) {
        val (svc, lang) = voiceTries.getOrNull(n) ?: run { voiceIme(); return }
        // un reconocedor nuevo cada vez: reusar uno que falló suele dar «ocupado» o error de cliente
        try { recognizer?.destroy() } catch (_: Exception) { }
        val r = try {
            if (svc != null) android.speech.SpeechRecognizer.createSpeechRecognizer(this, svc)
            else android.speech.SpeechRecognizer.createSpeechRecognizer(this)
        } catch (_: Exception) { null }
        recognizer = r
        if (r == null) { listen(n + 1); return }
        voiceHeard = false
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) { view?.voice(1, I18n.tr("HABLA AHORA")) }
            override fun onBeginningOfSpeech() { voiceHeard = true }
            override fun onRmsChanged(rmsdB: Float) { view?.voiceLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { view?.voice(1, I18n.tr("UN MOMENTO...")) }
            override fun onError(error: Int) {
                if (recognizer !== r || !listening) return // otro intento, o lo paraste tú
                val soft = error == android.speech.SpeechRecognizer.ERROR_NO_MATCH || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == android.speech.SpeechRecognizer.ERROR_NETWORK || error == android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                    error == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                // este servicio no sirve (no está, ocupado, sin ese idioma…): el siguiente, sin que se note
                if (!soft && !voiceHeard && listening && n + 1 < voiceTries.size) { listen(n + 1); return }
                listening = false
                ic()?.finishComposingText()
                val msg = when (error) {
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> I18n.tr("NO TE HE OIDO")
                    android.speech.SpeechRecognizer.ERROR_NETWORK, android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> I18n.tr("SIN CONEXION")
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> I18n.tr("FALTA PERMISO DEL MICRO")
                    else -> I18n.tr("VOZ NO DISPONIBLE") + " ($error)"
                }
                view?.voice(2, msg)
                handler.postDelayed({ if (!listening) { view?.voice(0, ""); refresh() } }, 1800)
                // ninguno funciona: el teclado de voz de Google
                if (!soft && !voiceHeard) handler.postDelayed({ if (!listening) voiceIme() }, 900)
            }
            override fun onPartialResults(partial: android.os.Bundle?) {
                val t = partial?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) { voiceHeard = true; ic()?.setComposingText(dictated(t), 1) }
            }
            override fun onResults(results: android.os.Bundle?) {
                listening = false
                // este funciona: la próxima vez se empieza por él
                svc?.let { Config(this@DotKeyboardService).prefs.edit().putString("kbVoiceSvc", it.flattenToString()).apply() }
                val t = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                val ic = ic()
                if (ic != null) {
                    if (!t.isNullOrBlank()) { ic.setComposingText(dictated(t) + " ", 1) }
                    ic.finishComposingText()
                }
                if (!t.isNullOrBlank() && learnOn) t.split(' ').forEach { w -> if (Predictor.isWord(w)) predictor.learn(w, null) }
                view?.voice(0, ""); lastFix = null; updateShift(); refresh()
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        if (lang != null) i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, lang)
        try {
            r.startListening(i)
            listening = true
            view?.voice(1, I18n.tr("UN MOMENTO..."))
        } catch (_: Exception) { listen(n + 1) }
    }

    /** Texto dictado listo para escribir: espacio delante si hace falta y mayúscula al empezar frase. */
    private fun dictated(t: String): String {
        val s = t.trim()
        return voiceLead + if (voiceCaps) s.replaceFirstChar { it.uppercase() } else s
    }

    /** Para el dictado; lo que ya se oyó se queda escrito. */
    private fun stopVoice() {
        if (!listening) return
        listening = false
        try { recognizer?.stopListening() } catch (_: Exception) { }
        try { recognizer?.cancel() } catch (_: Exception) { }
        ic()?.finishComposingText()
        view?.voice(0, "")
    }

    /** Sin reconocimiento de voz disponible para otras apps: se pasa al teclado de voz de Google si está. */
    private fun voiceIme() {
        val imm = getSystemService(InputMethodManager::class.java)
        val voice = imm?.enabledInputMethodList?.firstOrNull { info ->
            (0 until info.subtypeCount).any { info.getSubtypeAt(it).mode == "voice" }
        }
        if (voice != null && Build.VERSION.SDK_INT >= 28) { switchInputMethod(voice.id); return }
        android.widget.Toast.makeText(this, I18n.tr("Este móvil no tiene reconocimiento de voz. Instala o activa la app de Google."),
            android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onUpdateSelection(oss: Int, ose: Int, nss: Int, nse: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(oss, ose, nss, nse, cs, ce)
        // el cursor se movió (o es el eco de lo que acabamos de escribir): se mira después, sin frenar la tecla
        handler.removeCallbacks(selRefresh); handler.post(selRefresh)
    }

    private val selRefresh = Runnable { refresh(onlyIfChanged = true) }
    private var lastKey = ""

    private fun openSpell() {
        try {
            val tsm = getSystemService(Context.TEXT_SERVICES_MANAGER_SERVICE) as? android.view.textservice.TextServicesManager ?: return
            spell = tsm.newSpellCheckerSession(null, java.util.Locale("es", "ES"), object : android.view.textservice.SpellCheckerSession.SpellCheckerSessionListener {
                @Deprecated("Deprecated in Java")
                override fun onGetSuggestions(results: Array<out android.view.textservice.SuggestionsInfo>?) {}
                override fun onGetSentenceSuggestions(results: Array<out android.view.textservice.SentenceSuggestionsInfo>?) {
                    val r = results?.firstOrNull() ?: return
                    if (r.suggestionsCount == 0) return
                    val info = r.getSuggestionsInfoAt(0)
                    val word = pendingSpell.remove(info.cookie) ?: return
                    val a = info.suggestionsAttributes
                    val sugs = (0 until maxOf(0, info.suggestionsCount)).map { info.getSuggestionAt(it) }
                    spellCache[word] = Predictor.Spell(
                        inDictionary = a and android.view.textservice.SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY != 0,
                        typo = a and android.view.textservice.SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO != 0,
                        suggestions = sugs,
                        recommended = a and android.view.textservice.SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS != 0)
                    if (spellCache.size > 300) spellCache.remove(spellCache.keys.first())
                    handler.post { lateFix(word); refresh() }
                }
            }, true)
        } catch (_: Exception) { spell = null }
    }

    private val pendingSpell = HashMap<Int, String>()

    /** Palabra que ya terminaste (con espacio o signo) antes de que respondiera el corrector de Google. */
    private var waiting: Triple<String, String, String?>? = null // palabra, separador, anterior

    /** Llega tarde la respuesta del corrector: si el texto sigue igual, se corrige igualmente. */
    private fun lateFix(word: String) {
        val (w, sep, prev) = waiting ?: return
        if (w != word) return
        waiting = null
        val ic = ic() ?: return
        val fix = predictor.autocorrect(w, spellCache[w], google = true) ?: return
        val tail = w + sep
        if (ic.getTextBeforeCursor(tail.length + 1, 0)?.toString()?.let { it.endsWith(tail) && (it.length == tail.length || !it[0].isLetter()) } != true) return
        val out = Predictor.matchCase(fix, w)
        ic.beginBatchEdit(); ic.deleteSurroundingText(tail.length, 0); ic.commitText(out + sep, 1); ic.endBatchEdit()
        lastFix = w to (out + sep)
        if (learnOn) predictor.learn(out, prev)
    }
    private var cookie = 1

    private fun askSpell(word: String) {
        val s = spell ?: return
        if (word in spellCache || !spellAsked.add(word)) return
        if (spellAsked.size > 500) spellAsked.clear()
        val c = cookie++
        pendingSpell[c] = word
        try { s.getSentenceSuggestions(arrayOf(android.view.textservice.TextInfo(word, c, 0)), 4) } catch (_: Exception) { }
    }

    /** Palabra que estás escribiendo (justo antes del cursor) y la anterior. */
    private fun context(): Pair<String, String?> {
        val before = ic()?.getTextBeforeCursor(64, 0)?.toString() ?: return "" to null
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        val word = before.substring(i)
        var j = i
        while (j > 0 && before[j - 1] == ' ') j--
        var k = j
        while (k > 0 && before[k - 1].isLetter()) k--
        val prev = before.substring(k, j).takeIf { it.isNotEmpty() && j < i }
        return word to prev
    }

    /** Rellena la barra de sugerencias con la palabra actual. */
    private fun refresh(onlyIfChanged: Boolean = false) {
        val kv = view ?: return
        if (!suggestOn) { kv.setSlots(arrayOf("", "", ""), -1); return }
        val (word, prev) = context()
        val key = "$word\u0000$prev\u0000${spellCache.containsKey(word)}"
        if (onlyIfChanged && key == lastKey) return
        lastKey = key
        literal = -1
        if (word.isEmpty()) {
            val n = predictor.next(prev)
            slotWords = arrayOf(n.getOrElse(1) { "" }, n.getOrElse(0) { "" }, n.getOrElse(2) { "" })
            kv.setSlots(slotWords, -1)
            return
        }
        askSpell(word)
        val sp = spellCache[word]
        val fix = if (correctOn) predictor.autocorrect(word, sp, google = spell != null) else null
        val fromSpell = if (sp != null && !sp.inDictionary) sp.suggestions.filter { ' ' !in it } else emptyList()
        val cands = (listOfNotNull(fix) + fromSpell + predictor.complete(word, prev, 4))
            .map { Predictor.matchCase(it, word) }.distinct().filter { !it.equals(word, ignoreCase = false) }
        if (fix != null) {
            // en medio la corrección que se aplicará al pulsar espacio; a la izquierda lo que escribiste, tal cual
            literal = 0
            slotWords = arrayOf(word, cands.getOrElse(0) { "" }, cands.getOrElse(1) { "" })
            kv.setSlots(arrayOf("\"$word\"", slotWords[1], slotWords[2]), 1)
        } else {
            slotWords = arrayOf(cands.getOrElse(1) { "" }, cands.getOrElse(0) { "" }, cands.getOrElse(2) { "" })
            kv.setSlots(slotWords, -1)
        }
    }

    private fun pickSlot(slot: Int) {
        val ic = ic() ?: return
        val w = slotWords.getOrNull(slot)?.takeIf { it.isNotEmpty() } ?: return
        val (word, prev) = context()
        ic.beginBatchEdit()
        if (slot == literal) { predictor.accept(word); ic.commitText(" ", 1) }
        else { if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0); ic.commitText("$w ", 1) }
        ic.endBatchEdit()
        if (learnOn) predictor.learn(if (slot == literal) word else w, prev)
        lastFix = null
        updateShift()
        refresh()
    }

    private fun updateShift() {
        val kv = view ?: return
        if (kv.capsLock) return
        val ic = ic() ?: return
        val type = currentInputEditorInfo?.inputType ?: 0
        kv.shift = type != 0 && ic.getCursorCapsMode(type) != 0
    }

    private fun commit(s: String) {
        stopVoice()
        val ic = ic() ?: return
        val sep = s == " " || s == "." || s == "," || s == "?" || s == "!" || s == ";" || s == ":"
        if (sep && suggestOn) {
            val (word, prev) = context()
            val fix = if (correctOn && word.isNotEmpty()) predictor.autocorrect(word, spellCache[word], google = spell != null) else null
            if (fix != null) {
                val out = Predictor.matchCase(fix, word)
                ic.beginBatchEdit(); ic.deleteSurroundingText(word.length, 0); ic.commitText(out + s, 1); ic.endBatchEdit()
                lastFix = word to (out + s)
                if (learnOn) predictor.learn(out, prev)
            } else {
                ic.commitText(s, 1)
                lastFix = null
                if (learnOn && word.isNotEmpty()) predictor.learn(word, prev)
                // el corrector de Google aún no ha contestado por esta palabra: se corrige cuando conteste
                waiting = if (correctOn && word.isNotEmpty() && spell != null && word !in spellCache) {
                    if (word !in pendingSpell.values) { spellAsked.remove(word); askSpell(word) }; Triple(word, s, prev)
                } else null
            }
        } else {
            ic.commitText(s, 1)
            lastFix = null
            waiting = null
        }
        view?.let { if (it.shift && !it.capsLock && s.length == 1 && s[0].isLetter()) it.shift = false }
        if (s == " " || s == "." || s == "?" || s == "!") updateShift()
        refresh()
    }

    private fun delete() {
        stopVoice()
        val ic = ic() ?: return
        waiting = null
        // borrar justo después de una corrección automática la deshace (y esa palabra ya no se corrige)
        lastFix?.let { (orig, done) ->
            lastFix = null
            if (ic.getTextBeforeCursor(done.length, 0)?.toString() == done) {
                ic.beginBatchEdit(); ic.deleteSurroundingText(done.length, 0); ic.commitText(orig, 1); ic.endBatchEdit()
                predictor.accept(orig)
                updateShift(); refresh()
                return
            }
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) ic.commitText("", 1)
        else {
            // una letra o un emoji entero (los hay de varios caracteres: ❤️, 👍🏽, 👨‍👩‍👧…)
            val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
            val n = if (before.isEmpty()) 1 else {
                val it = java.text.BreakIterator.getCharacterInstance().apply { setText(before) }
                val start = it.preceding(before.length)
                if (start == java.text.BreakIterator.DONE) 1 else before.length - start
            }
            ic.deleteSurroundingText(n, 0)
        }
        updateShift()
        refresh()
    }

    private fun doEnter() {
        stopVoice()
        val ic = ic() ?: return
        lastFix = null
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val multiLine = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (!noEnter && !multiLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        updateShift()
    }
}

class KeyboardView(ctx: Context) : View(ctx) {

    interface Listener {
        fun text(s: String)
        fun backspace()
        fun enter()
        fun switchIme()
        /** Tocado el hueco [slot] (0, 1, 2) de la barra de sugerencias. */
        fun pick(slot: Int) {}
        /** Tocado el micrófono (o la barra mientras se dicta). */
        fun voice() {}
        /** Ir al teclado de Google (para todos sus emojis). */
        fun otherIme() {}
    }

    /**
     * [pops]: opciones al mantener pulsada (la primera queda elegida; se desliza para elegir otra).
     * [hint]: número pequeño en la esquina, como en Gboard. [target]: página a la que lleva una tecla de modo.
     */
    private class Key(val label: String, val w: Float = 1f, val type: Int = CHAR,
                      val pops: List<String> = emptyList(), val hint: String? = null, val target: Int = 0) {
        val rect = RectF()
    }

    companion object {
        private const val CHAR = 0
        private const val SHIFT = 1
        private const val BACK = 2
        private const val ENTER = 3
        private const val SPACE = 4
        private const val MODE = 5
        /** Tecla de la carita: abre los emojis. */
        private const val EMOJI = 6
        /** En los emojis: «MAS» lleva al teclado de Google. */
        private const val OTHER = 7

        /** Emojis de uso diario, en tres páginas de 30 (se dibujan tal cual: la matriz de puntos no sabe). */
        private val EMOJIS = listOf(
            listOf("😀", "😂", "🤣", "😊", "😍", "🥰", "😘", "😎", "🤔", "😅",
                "😢", "😭", "😡", "🥺", "😴", "🤗", "🙄", "😬", "😳", "🤯",
                "😇", "🥳", "😜", "😏", "😌", "🤒", "🤮", "🙂", "😤", "😱"),
            listOf("👍", "👎", "👏", "🙏", "💪", "👌", "✌️", "🤞", "👋", "🤝",
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍", "💔", "💕",
                "🙌", "💖", "✨", "🔥", "💯", "🎉", "⭐", "✅", "❌", "💤"),
            listOf("☀️", "🌧️", "🌙", "🌈", "🌸", "🍀", "🐶", "🐱", "☕", "🍕",
                "🍺", "🍷", "🎂", "⚽", "🏃", "🚴", "📚", "💻", "🎵", "🎮",
                "🏠", "✈️", "🚗", "💼", "💰", "📷", "🎁", "🛒", "💊", "🏖️"),
        )

        /** Páginas 3, 4 y 5: emojis. */
        private fun emojis(n: Int): List<List<Key>> = EMOJIS[n].chunked(10).map { r -> r.map { Key(it) } } + listOf(listOf(
            Key("ABC", 1.5f, MODE, target = 0), Key("${n + 1}/${EMOJIS.size} >", 2f, MODE, target = 3 + (n + 1) % EMOJIS.size),
            Key("MAS", 1.5f, OTHER), Key(" ", 3f, SPACE), Key("⌫", 2f, BACK)))

        // Igual que Gboard en español: fila de arriba con números al mantener, vocales con sus tildes
        private val POPS = mapOf(
            "Q" to listOf("1"), "W" to listOf("2"), "E" to listOf("3", "é", "è", "ë", "ê"), "R" to listOf("4"),
            "T" to listOf("5"), "Y" to listOf("6"), "U" to listOf("7", "ú", "ü", "ù", "û"), "I" to listOf("8", "í", "ï", "ì", "î"),
            "O" to listOf("9", "ó", "ò", "ö", "ô", "º"), "P" to listOf("0"),
            "A" to listOf("á", "à", "ä", "â", "ª"), "C" to listOf("ç"), "N" to listOf("ñ"),
            "." to listOf("…", "?", "!", ",", ";", ":", "-", "'", "\""),
            "?" to listOf("¿"), "!" to listOf("¡"), "€" to listOf("$", "£", "¥", "¢"), "-" to listOf("_", "–", "—"),
            "\"" to listOf("«", "»", "“", "”"), "'" to listOf("‘", "’"), "%" to listOf("‰"),
        )
        private fun k(c: String, w: Float = 1f) = Key(c, w, pops = POPS[c] ?: emptyList())

        /** Página 0: letras. */
        private fun letters(): List<List<Key>> = listOf(
            "QWERTYUIOP".mapIndexed { i, c -> Key("$c", pops = POPS["$c"]!!, hint = "${(i + 1) % 10}") },
            "ASDFGHJKLÑ".map { k("$it") },
            listOf(Key("⇧", 1.5f, SHIFT)) + "ZXCVBNM".map { k("$it") } + Key("⌫", 1.5f, BACK),
            listOf(Key("?123", 1.5f, MODE, target = 1), k(","), Key("☺", 1f, EMOJI), Key(" ", 4f, SPACE), k("."), Key("↵", 1.5f, ENTER)),
        )

        /** Página 1: números y símbolos (como el ?123 de Gboard). */
        private fun symbols(): List<List<Key>> = listOf(
            "1234567890".map { k("$it") },
            listOf("@", "#", "€", "_", "&", "-", "+", "(", ")", "/").map { k(it) },
            listOf(Key("=\\<", 1.5f, MODE, target = 2)) + listOf("*", "\"", "'", ":", ";", "!", "?").map { k(it) } + Key("⌫", 1.5f, BACK),
            listOf(Key("ABC", 1.5f, MODE, target = 0), k(","), Key(" ", 5f, SPACE), k("."), Key("↵", 1.5f, ENTER)),
        )

        /** Página 2: más símbolos (el =\< de Gboard). */
        private fun symbols2(): List<List<Key>> = listOf(
            listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆").map { k(it) },
            listOf("£", "¥", "$", "¢", "^", "°", "=", "{", "}", "\\").map { k(it) },
            listOf(Key("?123", 1.5f, MODE, target = 1)) + listOf("%", "©", "®", "™", "✓", "[", "]").map { k(it) } + Key("⌫", 1.5f, BACK),
            listOf(Key("ABC", 1.5f, MODE, target = 0), k("<"), Key(" ", 5f, SPACE), k(">"), Key("↵", 1.5f, ENTER)),
        )
    }

    var listener: Listener? = null
    var shift = false
        set(v) { field = v; invalidate() }
    var capsLock = false
        set(v) { field = v; invalidate() }
    /** 0 letras, 1 números y símbolos, 2 más símbolos. */
    private var page = 0
        set(v) { field = v; rows = when (v) { 1 -> symbols(); 2 -> symbols2(); in 3..5 -> emojis(v - 3); else -> letters() }; popup = null; requestLayout(); invalidate() }
    var symbols: Boolean
        get() = page != 0
        set(v) { page = if (v) 1 else 0 }
    var enterLabel = "↵"

    // ---- barra de sugerencias (encima de las teclas)
    /** Se muestra la barra (texto normal); en contraseñas, números… no. */
    var strip = true
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    private var slots = arrayOf("", "", "")
    private var slotHot = -1
    /** Micrófono a la derecha de la barra. */
    var mic = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** 0 nada, 1 escuchando, 2 aviso (p. ej. "no te he oído"); [voiceMsg] se ve en la barra. */
    private var voiceState = 0
    private var voiceMsg = ""
    /** Volumen de la voz (0..1) para la onda de puntos. */
    var voiceLevel = 0f
        set(v) { field = v; if (voiceState == 1) invalidate() }
    fun voice(state: Int, msg: String) { voiceState = state; voiceMsg = msg; voiceLevel = 0f; invalidate() }
    private val micW get() = if (mic) 52f * resources.displayMetrics.density else 0f
    private var stripDown = -1
    private val stripH get() = if (strip) 42f * resources.displayMetrics.density else 0f

    /** [hot]: hueco que se aplicará solo al pulsar espacio (se pinta en el color de acento). */
    fun setSlots(s: Array<String>, hot: Int) {
        if (s.contentEquals(slots) && hot == slotHot) return
        slots = s.copyOf(); slotHot = hot; invalidate()
    }

    private var rows = letters()
    private val d = resources.displayMetrics.density
    // Medidas parecidas a Gboard: teclas bajas y bien separadas
    private val keyH = 46f * d
    private val gap = 6f * d      // entre teclas de una fila
    private val vGap = 10f * d    // entre filas
    private val pad = 5f * d
    // ventanita de opciones al mantener pulsada
    private var popup: List<String>? = null
    private var popupSel = 0
    private val popupRect = RectF()
    private var bottomInset = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var pressed: Key? = null
    private var longFired = false
    private var lastShiftTap = 0L

    // Colores (del fondo elegido en Punto)
    private var bg = Color.BLACK
    private var keyBg = Color.rgb(28, 28, 28)
    private var keyBg2 = Color.rgb(18, 18, 18)
    private var fg = Color.WHITE
    private var dim = Color.GRAY
    private var accent = Color.rgb(215, 25, 33)

    init {
        applyTheme()
        isHapticFeedbackEnabled = true
        setOnApplyWindowInsetsListener { _, insets ->
            val raw = if (Build.VERSION.SDK_INT >= 30) maxOf(
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                insets.getInsets(WindowInsets.Type.tappableElement()).bottom)
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            // Con gestos, Android pinta debajo del teclado los botones "ocultar" y "cambiar teclado":
            // se deja siempre hueco suficiente para ellos (la barra con gestos mide menos que esos botones)
            val b = if (raw > 0) maxOf(raw, (52 * d).toInt()) else 0
            if (b != bottomInset) { bottomInset = b; requestLayout() }
            insets
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); requestApplyInsets() }

    fun applyTheme() {
        val pal = Wallpapers.byId(Config(context).wallpaper).palette
        bg = pal.bg
        fg = pal.fg
        dim = pal.dim
        accent = pal.accent
        keyBg = mix(pal.bg, pal.fg, if (pal.isLight) 0.07f else 0.11f)
        keyBg2 = mix(pal.bg, pal.fg, if (pal.isLight) 0.16f else 0.05f)
        invalidate()
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val h = (stripH + pad * 2 + rows.size * keyH + (rows.size - 1) * vGap + 6 * d).toInt() + bottomInset
        setMeasuredDimension(MeasureSpec.getSize(wSpec), h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = layoutKeys()

    private fun layoutKeys() {
        val unitsMax = 10f
        val unit = (width - pad * 2 - gap * (unitsMax - 1)) / unitsMax
        var y = stripH + pad + 3 * d
        for (row in rows) {
            val total = row.sumOf { it.w.toDouble() }.toFloat()
            val rowW = total * unit + (row.size - 1) * gap + (total - row.size) * gap
            var x = (width - rowW) / 2f
            for (k in row) {
                val kw = k.w * unit + (k.w - 1f) * gap
                k.rect.set(x, y, x + kw, y + keyH)
                x += kw + gap
            }
            y += keyH + vGap
        }
    }

    // Las teclas sin pulsar se pintan una vez en una imagen y se reutilizan: al teclear solo se repinta
    // la tecla pulsada y la barra de sugerencias (antes se redibujaban todas, punto a punto, en cada toque).
    private var keysBmp: android.graphics.Bitmap? = null
    private var keysSig = ""

    private fun keysSignature(): String {
        val r = rows.first().first().rect
        return "$width,$height,$shift,$capsLock,$page,$enterLabel,$bg,$fg,$accent,$keyBg,$keyBg2,$dim,$strip," +
            "${System.identityHashCode(rows)},${r.left},${r.top}"
    }

    override fun onDraw(c: Canvas) {
        if (rows.first().first().rect.isEmpty) layoutKeys()
        if (width <= 0 || height <= 0) return
        val sig = keysSignature()
        var bmp = keysBmp
        if (bmp == null || sig != keysSig || bmp.width != width || bmp.height != height) {
            if (bmp == null || bmp.width != width || bmp.height != height) {
                bmp?.recycle()
                bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                keysBmp = bmp
            }
            val kc = Canvas(bmp!!)
            kc.drawColor(bg)
            for (row in rows) for (k in row) drawKey(kc, k, false)
            keysSig = sig
        }
        c.drawBitmap(bmp!!, 0f, 0f, null)
        drawStrip(c)
        pressed?.let { drawKey(c, it, true) }
        drawPopup(c)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        keysBmp?.recycle(); keysBmp = null; keysSig = ""
    }

    private fun drawKey(c: Canvas, k: Key, isPressed: Boolean) {
        val radius = 10f * d
        val special = k.type != CHAR && k.type != SPACE
        paint.color = when {
            isPressed -> fg
            k.type == ENTER -> accent
            k.type == SHIFT && (shift || capsLock) -> fg
            special -> keyBg2
            else -> keyBg
        }
        c.drawRoundRect(k.rect, radius, radius, paint)
        val labelColor = when {
            isPressed -> bg
            k.type == ENTER -> Color.WHITE
            k.type == SHIFT && (shift || capsLock) -> bg
            k.type == MODE -> dim
            else -> fg
        }
        if (k.type == EMOJI) { drawSmiley(c, k.rect.centerX(), k.rect.centerY(), 2.3f * d, labelColor); return }
        val text = when (k.type) {
            ENTER -> enterLabel
            SPACE -> ""
            // las letras se ven en minúscula y pasan a mayúscula con ⇧, como en Gboard
            CHAR -> if (k.label.length == 1 && k.label[0].isLetter()) caseOf(k.label) else k.label
            else -> k.label
        }
        val dot = when {
            text.length > 1 -> 2.0f * d
            k.type == SHIFT || k.type == BACK || k.type == ENTER -> 3.4f * d
            else -> 3.0f * d
        }
        drawDots(c, text, k.rect.centerX(), k.rect.centerY(), dot, labelColor)
        if (k.type == SPACE) { // tres puntos discretos
            paint.color = dim
            for (i in -1..1) c.drawCircle(k.rect.centerX() + i * 6 * d, k.rect.centerY(), 1.4f * d, paint)
        }
        // número pequeño en la esquina de la fila de arriba (mantener = número)
        k.hint?.let { drawDots(c, it, k.rect.right - 7 * d, k.rect.top + 8 * d, 1.1f * d, dim) }
        if (k.type == SHIFT && capsLock) { paint.color = accent; c.drawCircle(k.rect.centerX(), k.rect.bottom - 7 * d, 2f * d, paint) }
    }

    /** Carita de puntos (9×8) para la tecla de los emojis. */
    private fun drawSmiley(c: Canvas, cx: Float, cy: Float, dot: Float, color: Int) {
        val rows = listOf("..#####..", ".#.....#.", "#..#.#..#", "#.......#", "#.#...#.#", "#..###..#", ".#.....#.", "..#####..")
        paint.color = color
        val left = cx - 9 * dot / 2f; val top = cy - 8 * dot / 2f
        for ((r, row) in rows.withIndex()) for ((col, ch) in row.withIndex()) if (ch == '#')
            c.drawCircle(left + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
    }

    /** Marcas de las letras con tilde (posiciones columna/fila por encima del glifo 5×7). */
    private val MARKS = mapOf(
        '\u0301' to listOf(3 to -2, 2 to -1), '\u0300' to listOf(1 to -2, 2 to -1),
        '\u0308' to listOf(1 to -1, 3 to -1), '\u0302' to listOf(1 to -1, 2 to -2, 3 to -1),
        '\u0303' to listOf(0 to -1, 1 to -2, 2 to -1, 3 to -2),
    )

    private fun drawDots(c: Canvas, text: String, cx: Float, cy: Float, dot: Float, color: Int) {
        if (text.isEmpty()) return
        // una letra con tilde (é, ü, ô…): la base y la marca encima, en puntos
        val nfd = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        if (text.length == 1 && nfd.length == 2 && MARKS.containsKey(nfd[1]) && DotFont.canRenderExact(nfd.substring(0, 1))) {
            val lowerCase = nfd[0].isLowerCase()
            // la marca va separada de la letra por una fila vacía (si no, í / ì / ï no se distinguen)
            val shift = if (lowerCase) dot * 0.5f else dot * 1.5f
            val top = cy - DotFont.H * dot / 2f + shift
            val left = cx - (DotFont.W * dot) / 2f
            paint.color = color
            val g = DotFont.glyph(nfd[0])
            // en minúscula se quitan las dos filas de arriba (el punto de la i): ahí va la marca
            for (r in (if (lowerCase) 2 else 0) until DotFont.H) for (col in 0 until DotFont.W) if (g[r * DotFont.W + col])
                c.drawCircle(left + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
            val k = if (lowerCase) 1 else -1
            for ((col, row) in MARKS[nfd[1]]!!) c.drawCircle(left + col * dot + dot / 2, top + (row + k) * dot + dot / 2, dot * 0.42f, paint)
            return
        }
        val t = when {
            DotFont.canRenderExact(text) -> text // respeta minúsculas
            DotFont.canRender(text) -> DotFont.normalize(text)
            else -> text
        }
        if (!DotFont.canRender(t)) {
            paint.color = color; paint.textSize = dot * 8f; paint.textAlign = Paint.Align.CENTER
            c.drawText(text, cx, cy + dot * 3f, paint); return
        }
        val w = t.length * (DotFont.W + 1) * dot - dot
        var x = cx - w / 2f
        val top = cy - DotFont.H * dot / 2f
        paint.color = color
        for (ch in t) {
            val g = DotFont.glyph(ch)
            for (r in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[r * DotFont.W + col])
                c.drawCircle(x + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
            x += (DotFont.W + 1) * dot
        }
    }

    private fun drawStrip(c: Canvas) {
        if (!strip) return
        val cy = stripH / 2f + 2 * d
        if (mic) drawMic(c, width - micW / 2f, cy, if (voiceState == 1 || stripDown == 3) accent else dim)
        if (voiceState != 0) { // dictando: mensaje y una onda de puntos que sigue tu voz
            val area = width - micW
            val col = if (voiceState == 1) accent else dim
            val dot = 2.0f * d
            val msgW = voiceMsg.length * (DotFont.W + 1) * dot
            drawWord(c, voiceMsg, 14 * d + msgW / 2f, cy, dot, col)
            if (voiceState == 1) {
                val x0 = 14 * d + msgW + 16 * d
                val n = ((area - x0 - 10 * d) / (5 * d)).toInt().coerceAtLeast(0)
                val t = System.nanoTime() / 1e9f
                paint.color = col
                for (i in 0 until n) {
                    val amp = voiceLevel * (0.5f + 0.5f * kotlin.math.sin(t * 9f + i * 0.7f)) * stripH * 0.28f
                    val x = x0 + i * 5 * d
                    c.drawCircle(x, cy - amp, 1.4f * d, paint)
                    if (amp > 2 * d) c.drawCircle(x, cy + amp, 1.4f * d, paint)
                }
                postInvalidateDelayed(50)
            }
            return
        }
        val cw = (width - micW) / 3f
        for (i in 0 until 3) {
            if (i == stripDown) { paint.color = keyBg; c.drawRoundRect(i * cw + 4 * d, 4 * d, (i + 1) * cw - 4 * d, stripH - 2 * d, 8 * d, 8 * d, paint) }
            if (i > 0) { paint.color = dim; paint.alpha = 90; c.drawRect(i * cw - 0.5f * d, stripH * 0.3f, i * cw + 0.5f * d, stripH * 0.75f, paint); paint.alpha = 255 }
            val w = slots[i]
            if (w.isEmpty()) continue
            val col = when { i == slotHot -> accent; i == 1 -> fg; else -> dim }
            // la palabra en puntos (con sus tildes), más pequeña si no cabe
            val dot = minOf(2.0f * d, (cw - 14 * d) / (w.length * (DotFont.W + 1)))
            drawWord(c, w, i * cw + cw / 2f, cy, dot, col)
        }
    }

    /** Micrófono de puntos (7×9). */
    private fun drawMic(c: Canvas, cx: Float, cy: Float, color: Int) {
        val rows = arrayOf("..###..", "..###..", "..###..", "#.###.#", "#.###.#", ".#...#.", "..###..", "...#...", ".#####.")
        val dot = 2.4f * d
        val x0 = cx - 3 * dot; val y0 = cy - 4 * dot
        paint.color = color
        for (r in rows.indices) for (col in 0 until 7) if (rows[r][col] == '#')
            c.drawCircle(x0 + col * dot, y0 + r * dot, dot * 0.42f, paint)
    }

    /** Palabra letra a letra, cada una con su tilde si la lleva. */
    private fun drawWord(c: Canvas, w: String, cx: Float, cy: Float, dot: Float, color: Int) {
        val step = (DotFont.W + 1) * dot
        var x = cx - (w.length * step - dot) / 2f + DotFont.W * dot / 2f
        for (ch in w) { drawDots(c, ch.toString(), x, cy, dot, color); x += step }
    }

    /** Hueco de la barra bajo el dedo: 0..2 sugerencias, 3 micrófono (o toda la barra mientras se dicta). */
    private fun stripSlot(x: Float, y: Float) = when {
        !strip || y >= stripH -> -1
        voiceState == 1 || (mic && x >= width - micW) -> 3
        else -> (x / ((width - micW) / 3f)).toInt().coerceIn(0, 2)
    }

    private fun keyAt(x: Float, y: Float): Key? {
        var best: Key? = null; var bestD = Float.MAX_VALUE
        for (row in rows) for (k in row) {
            if (k.rect.contains(x, y)) return k
            val dx = maxOf(k.rect.left - x, 0f, x - k.rect.right)
            val dy = maxOf(k.rect.top - y, 0f, y - k.rect.bottom) * gap / vGap
            val dd = dx * dx + dy * dy
            if (dd < bestD) { bestD = dd; best = k }
        }
        return if (bestD < (gap * 2) * (gap * 2)) best else null
    }

    private val longPress = Runnable {
        val k = pressed ?: return@Runnable
        when {
            k.type == BACK -> { longFired = true; repeatDelete.run() }
            k.type == SPACE -> { longFired = true; listener?.switchIme() }
            k.pops.size == 1 -> {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener?.text(caseOf(k.pops[0]))
            }
            k.pops.size > 1 -> {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openPopup(k)
            }
        }
    }

    private fun openPopup(k: Key) {
        val opts = k.pops
        val cw = maxOf(k.rect.width(), 34f * d)
        val w = cw * opts.size
        var left = k.rect.left
        if (left + w > width - pad) left = width - pad - w
        if (left < pad) left = pad
        popupRect.set(left, k.rect.top - keyH - 8 * d, left + w, k.rect.top - 8 * d)
        if (popupRect.top < 0) popupRect.offset(0f, -popupRect.top)
        popup = opts; popupSel = 0
        invalidate()
    }

    private fun selectPopup(x: Float) {
        val opts = popup ?: return
        val cw = popupRect.width() / opts.size
        val sel = ((x - popupRect.left) / cw).toInt().coerceIn(0, opts.size - 1)
        if (sel != popupSel) { popupSel = sel; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); invalidate() }
    }

    private fun drawPopup(c: Canvas) {
        val opts = popup ?: return
        paint.color = keyBg2; paint.alpha = 255
        val r = 12f * d
        paint.color = mix(bg, fg, 0.18f)
        c.drawRoundRect(popupRect.left - 4 * d, popupRect.top - 4 * d, popupRect.right + 4 * d, popupRect.bottom + 4 * d, r, r, paint)
        val cw = popupRect.width() / opts.size
        for ((i, o) in opts.withIndex()) {
            val cell = RectF(popupRect.left + i * cw, popupRect.top, popupRect.left + (i + 1) * cw, popupRect.bottom)
            if (i == popupSel) { paint.color = accent; c.drawRoundRect(cell, 9f * d, 9f * d, paint) }
            drawDots(c, caseOf(o), cell.centerX(), cell.centerY(), 2.8f * d, if (i == popupSel) Color.WHITE else fg)
        }
    }

    private val repeatDelete = object : Runnable {
        override fun run() {
            if (pressed?.type != BACK) return
            listener?.backspace()
            handler.postDelayed(this, 55)
        }
    }

    private fun caseOf(s: String) = if (shift || capsLock) s.uppercase() else s.lowercase()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stripDown = stripSlot(e.x, e.y)
                if (stripDown >= 0) {
                    if (stripDown < 3 && slots[stripDown].isEmpty()) stripDown = -1 else performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    invalidate(); return true
                }
                val k = keyAt(e.x, e.y) ?: return true
                pressed = k; longFired = false
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                handler.postDelayed(longPress, if (k.type == BACK) 380L else 420L)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (stripDown >= 0) { if (stripSlot(e.x, e.y) != stripDown) { stripDown = -1; invalidate() }; return true }
                if (popup != null) { selectPopup(e.x); return true }
                val k = keyAt(e.x, e.y)
                if (k !== pressed && pressed?.type != BACK) {
                    handler.removeCallbacks(longPress)
                    pressed = k; longFired = false
                    if (k != null) handler.postDelayed(longPress, 420L)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (stripDown >= 0) {
                    val sl = stripDown; stripDown = -1; invalidate()
                    if (sl == 3) listener?.voice() else listener?.pick(sl)
                    return true
                }
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeatDelete)
                val k = pressed
                pressed = null
                val opts = popup
                if (opts != null) { popup = null; listener?.text(caseOf(opts[popupSel])) }
                else if (k != null && !longFired) release(k)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                stripDown = -1
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeatDelete)
                pressed = null; popup = null; invalidate()
            }
        }
        return true
    }

    private fun release(k: Key) {
        when (k.type) {
            CHAR -> listener?.text(caseOf(k.label))
            SPACE -> listener?.text(" ")
            BACK -> listener?.backspace()
            ENTER -> listener?.enter()
            MODE -> page = k.target
            EMOJI -> page = 3
            OTHER -> listener?.otherIme()
            SHIFT -> {
                val now = System.currentTimeMillis()
                when {
                    capsLock -> { capsLock = false; shift = false }
                    now - lastShiftTap < 350 -> { capsLock = true; shift = true }
                    else -> shift = !shift
                }
                lastShiftTap = now
            }
        }
    }
}
