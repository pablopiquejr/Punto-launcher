package com.tinta.launcher

import android.content.Context
import java.util.Locale

/**
 * Idioma de Punto: español (el de siempre) o inglés.
 * Los textos están escritos en español en el código; en inglés se traducen al pintarse (textos de puntos,
 * avisos, diálogos y notificaciones) con [tr]. El diccionario admite huecos "*" para números o nombres
 * ("PAUSA CADA * MIN"), y si una frase entera no está, se traducen sus trozos ("FONDO ANIMADO: SI").
 */
object I18n {
    @Volatile private var app: Context? = null
    private var last: String? = null

    /** Punto está en inglés (se lee de los ajustes cada vez: cambia al momento en todas las pantallas). */
    val en: Boolean get() {
        val lang = app?.let { Config(it).lang } ?: return false
        if (lang != last) { last = lang; synchronized(cache) { cache.clear() } }
        return lang == "en"
    }

    /** Solo pruebas: textos que se quedaron sin traducir. */
    var missing: MutableSet<String>? = null

    fun init(ctx: Context) { app = ctx.applicationContext }
    fun set(ctx: Context, lang: String) { app = ctx.applicationContext; Config(ctx).lang = lang }

    /** Idioma por defecto: el del móvil (español si está en español; si no, inglés). */
    fun systemDefault(): String =
        System.getProperty("punto.lang") ?: if (Locale.getDefault().language == "es") "es" else "en"

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 600
    }

    fun tr(s: String): String {
        if (!en || s.isBlank()) return s
        synchronized(cache) { cache[s]?.let { return it } }
        val out = translate(s, 0)
        if (out == s) missing?.add(s)
        synchronized(cache) { cache[s] = out }
        return out
    }

    fun tr(s: CharSequence?): CharSequence? = if (s == null || !en) s else tr(s.toString())

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").uppercase(Locale.ROOT)
    private fun allCaps(s: String) = s.none { it.isLowerCase() }

    private val SEP = Regex("( · | › | > |: |\\n| \\+ |^\\+ | - |^< | >$|…$|\\.\\.\\.$| \\(|\\)$|\\. )")

    private val exact = HashMap<String, String>()
    /** [multi]: el patrón incluye separadores (" · ", ": "…) y se prueba con la frase entera antes de partirla. */
    private class Tpl(val re: Regex, val en: String, val multi: Boolean)
    private val templates = ArrayList<Tpl>()

    init {
        for (line in DICT.lines()) {
            val i = line.indexOf(" => ")
            if (i < 0) continue
            val k = norm(line.substring(0, i)); val v = line.substring(i + 4).trim()
            if ('*' in k) {
                // un hueco nunca se come un separador: "* DE *" no puede tragarse "1 H · SUMA DE TODAS"
                val re = Regex("^" + k.split('*').joinToString("((?:(?! · |: | › ).)+?)") { Regex.escape(it) } + "$")
                templates += Tpl(re, v, SEP.containsMatchIn(k.replace("*", "X")))
            } else exact[k] = v
        }
        // los más largos primero, para que "PAUSA CADA * MIN" gane a "* MIN"
        templates.sortByDescending { it.re.pattern.length }
    }

    private fun lookup(s: String, depth: Int, multiOnly: Boolean = false): String? {
        val core = s.trim()
        if (core.isEmpty()) return null
        val k = norm(core)
        val hit = exact[k]?.let { caseLike(it, core) } ?: run {
            for (t in templates) {
                if (multiOnly && !t.multi) continue
                val m = t.re.matchEntire(k) ?: continue
                // los huecos se recogen del texto original (mismo largo que en mayúsculas)
                val parts = m.groups.drop(1).map { g ->
                    val v = core.substring(g!!.range.first.coerceAtMost(core.length), (g.range.last + 1).coerceAtMost(core.length))
                    if (depth < 2) translate(v, depth + 1) else v
                }
                var i = 0
                val filled = Regex("\\*").replace(caseLike(t.en, core)) { parts.getOrElse(i++) { "" }.replace("$", "\\$") }
                return@run filled
            }
            null
        } ?: return null
        val lead = s.takeWhile { it.isWhitespace() }; val trail = s.takeLastWhile { it.isWhitespace() }
        return lead + hit + trail
    }

    private fun caseLike(v: String, like: String) = if (allCaps(like) && like.any { it.isLetter() }) v.uppercase(Locale.ROOT) else v

    /** Separadores entre trozos que se traducen por separado. */

    private fun translate(s: String, depth: Int): String {
        // 1) la frase entera (exacta o con un patrón que lleva separadores); 2) por trozos; 3) patrones sencillos
        lookup(s, depth, multiOnly = true)?.let { return it }
        val sb = StringBuilder(); var last = 0; var any = false
        for (m in SEP.findAll(s)) {
            val piece = s.substring(last, m.range.first)
            sb.append(lookup(piece, depth)?.also { any = true } ?: piece)
            sb.append(m.value); last = m.range.last + 1
        }
        if (last == 0) return lookup(s, depth) ?: s
        val piece = s.substring(last)
        sb.append(lookup(piece, depth)?.also { any = true } ?: piece)
        return if (any) sb.toString() else lookup(s, depth) ?: s
    }

    // Español => inglés. "*" = hueco (número, nombre…). Las mayúsculas se copian del texto original.
    private const val DICT = """
SI => YES
NO => NO
NADA => NONE
NUNCA => NEVER
AUTO => AUTO
OK => OK
ACTIVO => ON
ACTIVAR => TURN ON
APAGADO => OFF
NO HAY => NONE
NO · ACTIVAR => NO · TURN ON
SI · SIN PREGUNTAR => YES · WITHOUT ASKING
Cancelar => Cancel
Guardar => Save
Original => Original
Nada => Nothing
Subir => Move up
Bajar => Move down
Renombrar => Rename
Desinstalar => Uninstall
Ajustes => Settings
AJUSTES => SETTINGS
Tiempo => Weather
TIEMPO => WEATHER
INICIO => HOME
CANCELAR => CANCEL
SALIR => EXIT
BORRAR => CLEAR
CAMBIAR => CHANGE
DESHACER => UNDO
GUARDAR > => SAVE >
APPS => APPS
* APPS => * APPS
* APPS > => * APPS >

Renombrar * => Rename *
El nombre que verás en Punto. Al buscar, el nombre original también sigue funcionando. Déjalo vacío para volver a «*». => The name you'll see in Punto. Searching by the original name still works. Leave it empty to go back to "*".
p. ej. banco, dinero, nómina => e.g. bank, money, salary
Etiquetas de * => Tags for *
Palabras con las que quieres encontrar esta app al buscar, separadas por comas. => Words you want to find this app with when searching, separated by commas.
Renombrar (ahora: *) => Rename (now: *)
Etiquetas para buscar => Search tags

Bloqueo de apps => App blocking
* (libre) => * (free)
quedan * => * left
límite pasado => limit passed
Todas: * de * => All apps: * of *
Todas => All apps
HOY * MIN => TODAY * MIN
BUSCAR => CHECK
TIENES * => YOU HAVE *
TOCA => TAP
VERSION * => VERSION *
ahora => now
Diario => Diary
Te falta => Still missing
cómo te has sentido => how you felt
algo por lo que estar agradecido => something to be grateful for
algo a mejorar => something to improve
algo que quieres conseguir => something you want to achieve
Te falta el diario de ayer => Yesterday's diary is not done
Cuenta cómo fue: cómo te sentiste, algo por lo que estar agradecido, algo a mejorar y algo que quieres conseguir. => Tell how it went: how you felt, something to be grateful for, something to improve and something you want to achieve.
Guardado => Saved
RESUMEN CON IA => AI SUMMARY
LA IA ESTA ESCRIBIENDO EL RESUMEN… => THE AI IS WRITING THE SUMMARY…
LA IA DEL MOVIL ESTA ESCRIBIENDO EL RESUMEN… PUEDE TARDAR UN MINUTO => THE PHONE'S AI IS WRITING THE SUMMARY… IT MAY TAKE A MINUTE
ESCRITO POR LA IA DEL MOVIL => WRITTEN BY THE PHONE'S AI
ESCRITO POR GEMINI => WRITTEN BY GEMINI
Modelo => Model
el más reciente => the newest
OTRA VERSION => ANOTHER VERSION
REINTENTAR => TRY AGAIN
PRIVADO => PRIVATE
NUBE => CLOUD
SIN IA => NO AI
La IA de Google (Gemini) escribe el resumen con tu clave. Se envía a Google el texto del periodo que miras. => Google's AI (Gemini) writes the summary with your key. The text of the period you're viewing is sent to Google.
GEMINI · CON CLAVE => GEMINI · KEY SAVED
GEMINI · SIN CLAVE => GEMINI · NO KEY
CAMBIAR CLAVE => CHANGE KEY
PONER CLAVE => ADD KEY
Sin IA: ves el resumen sencillo, hecho con tus datos. => No AI: you see the simple summary, made from your data.
El modelo funciona dentro del móvil, sin internet: nada de lo que escribes sale del teléfono. => The model runs inside the phone, offline: nothing you write leaves the phone.
GUARDANDO EL MODELO… => SAVING THE MODEL…
DESCARGANDO EL MODELO… => DOWNLOADING THE MODEL…
MODELO LISTO => MODEL READY
NO DESCARGADO => NOT DOWNLOADED
CAMBIAR MODELO => CHANGE MODEL
BORRAR MODELO => DELETE MODEL
IMPORTAR ARCHIVO => IMPORT FILE
DESCARGAR DESDE URL => DOWNLOAD FROM URL
IMPORTAR MODELO => IMPORT MODEL
Hace falta un modelo .litertlm (de 0,5 a 3 GB), por ejemplo Gemma 3 1B de litert-community en Hugging Face. Se guarda una vez y ya funciona sin internet. => You need a .litertlm model (0.5 to 3 GB), for example Gemma 3 1B from litert-community on Hugging Face. It's saved once and then works offline.
La descarga ha fallado => The download failed
Revisa la dirección. Si es un modelo Gemma de Hugging Face, acepta antes su licencia y pon tu token. => Check the address. If it's a Gemma model from Hugging Face, accept its license first and add your token.
No hay modelo en el móvil => There's no model on the phone
Para el resumen privado hace falta un modelo .litertlm. Puedes importarlo desde un archivo del móvil o descargarlo. Mientras, ves el resumen sencillo. => The private summary needs a .litertlm model. You can import it from a file on the phone or download it. Meanwhile, you see the simple summary.
Importar archivo => Import file
Descargar => Download
Luego => Later
Cambiar modelo => Change model
Borrar modelo => Delete model
Borrar => Delete
Se libera el espacio. Para volver a tener el resumen privado tendrás que importarlo otra vez. => The space is freed. To get the private summary back you'll need to import it again.
Token (solo si lo pide) => Token (only if required)
Descargar modelo => Download model
Pega la dirección de un modelo .litertlm (por ejemplo, de huggingface.co/litert-community). Si es un modelo Gemma, antes acepta su licencia en Hugging Face y pega tu token de lectura. Solo se descarga el modelo: tu diario no se envía. => Paste the address of a .litertlm model (for example, from huggingface.co/litert-community). If it's a Gemma model, first accept its license on Hugging Face and paste your read token. Only the model is downloaded: your diary is not sent.
Pega tu clave de API de Gemini (gratis en aistudio.google.com). Ojo: con este modo, el texto del periodo que miras se envía a Google y, con la clave gratuita, Google puede usarlo para mejorar sus productos. El modelo puedes dejarlo vacío. => Paste your Gemini API key (free at aistudio.google.com). Note: in this mode, the text of the period you're viewing is sent to Google and, with the free key, Google may use it to improve its products. You can leave the model empty.
Usar Gemini => Use Gemini
Para el resumen privado con IA hace falta importar un modelo. => The private AI summary needs an imported model.
No hay selector de archivos => No file picker available
Modelo del diario => Diary model
Todo se guarda solo en este móvil. Para el resumen con Gemini se envía a Google el texto de ese periodo. => Everything is saved only on this phone. For the Gemini summary, that period's text is sent to Google.
La clave de Gemini no es válida. Revísala en el apartado RESUMEN CON IA. => The Gemini key is not valid. Check it in the AI SUMMARY section.
Gemini está saturado o has llegado a tu límite de hoy. Prueba más tarde. => Gemini is busy or you've reached your limit for today. Try again later.
La IA no ha querido hacer este resumen. Mientras, tienes el resumen sencillo. => The AI declined to write this summary. Meanwhile, here is the simple summary.
Para el resumen privado hace falta importar un modelo. => The private summary needs an imported model.
El modelo del móvil no ha podido escribir el resumen (puede que le falte memoria). Mientras, tienes el resumen sencillo. => The phone's model couldn't write the summary (it may be short on memory). Meanwhile, here is the simple summary.
No se pudo conectar con Gemini. Mientras, tienes el resumen sencillo. => Couldn't connect to Gemini. Meanwhile, here is the simple summary.
REGENERAR RESUMEN IA => REGENERATE AI SUMMARY
ACEPTAR LICENCIA => ACCEPT LICENSE
PEGAR TOKEN => PASTE TOKEN
Pulsa DESCARGAR y se baja solo el modelo recomendado (Gemma 3 1B, unos 600 MB). También puedes pegar el enlace de otro. => Tap DOWNLOAD and the recommended model (Gemma 3 1B, about 600 MB) downloads by itself. You can also paste the link of another one.
El modelo recomendado (Gemma 3 1B, unos 600 MB) se baja solo cuando tengas WiFi. También puedes descargarlo ahora con datos (te lo pregunta antes) o pegar el enlace de otro. => The recommended model (Gemma 3 1B, about 600 MB) downloads by itself when you're on WiFi. You can also download it now with mobile data (it asks first) or paste the link of another one.
Este modelo pide aceptar su licencia una vez: abre su página, entra con tu cuenta de Hugging Face y pulsa aceptar. Luego crea un token de lectura (Settings > Access Tokens) y pégalo aquí. Después se descarga solo. => This model asks you to accept its license once: open its page, sign in with your Hugging Face account and accept. Then create a read token (Settings > Access Tokens) and paste it here. After that it downloads by itself.
Pegar enlace => Paste link
Usar el recomendado (Gemma 3 1B) => Use the recommended one (Gemma 3 1B)
Se libera el espacio. Para volver a tener el resumen privado tendrás que descargarlo otra vez. => The space is freed. To get the private summary back you'll need to download it again.
Pegar enlace del modelo => Paste the model link
Pega el enlace de la página del modelo en Hugging Face (o de un archivo .litertlm). La app elige el archivo para el móvil y lo descarga. El token solo hace falta si el modelo pide aceptar una licencia. Tu diario no se envía. => Paste the link of the model's page on Hugging Face (or of a .litertlm file). The app picks the file for phones and downloads it. The token is only needed if the model asks you to accept a license. Your diary is not sent.
Token de Hugging Face => Hugging Face token
Pega tu token de lectura. Solo se usa para descargar el modelo y se guarda en este móvil. => Paste your read token. It's only used to download the model and is saved on this phone.
El enlace tiene que empezar por https:// => The link must start with https://
Estás con datos móviles => You're on mobile data
El modelo ocupa unos 600 MB. ¿Lo descargo ahora con tus datos o espero a que tengas WiFi? => The model is about 600 MB. Download it now with your data or wait until you're on WiFi?
Descargar con datos => Download with data
Esperar al WiFi => Wait for WiFi
Para el resumen privado con IA hace falta descargar el modelo (una sola vez). => The private AI summary needs the model to be downloaded (only once).
Para el resumen privado hace falta descargar el modelo. => The private summary needs the model to be downloaded.
GENERAR RESUMEN CON IA => GENERATE AI SUMMARY
REGENERAR RESUMEN CON IA => REGENERATE AI SUMMARY
ESCRIBIENDO EL RESUMEN… => WRITING THE SUMMARY…
Puede tardar un minuto. Puedes salir: te llega una notificación con el resumen. => It may take a minute. You can leave: you'll get a notification with the summary.
Te llega una notificación con el resumen. => You'll get a notification with the summary.
Resúmenes del diario => Diary summaries
Resumen de tu semana => Summary of your week
Resumen de tu mes => Summary of your month
Resumen de tu año => Summary of your year
IDIOMA DEL RESUMEN => SUMMARY LANGUAGE
COMO PUNTO => LIKE PUNTO
ESPAÑOL => SPANISH
INGLES => ENGLISH
EN INGLES => IN ENGLISH
EN ESPAÑOL => IN SPANISH
TUS NOTAS SE TRADUJERON AL INGLES => YOUR NOTES WERE TRANSLATED INTO ENGLISH
TUS NOTAS SE TRADUJERON AL ESPAÑOL => YOUR NOTES WERE TRANSLATED INTO SPANISH
TRADUCIENDO TUS NOTAS AL INGLES… => TRANSLATING YOUR NOTES INTO ENGLISH…
TRADUCIENDO TUS NOTAS AL ESPAÑOL… => TRANSLATING YOUR NOTES INTO SPANISH…
VER LO QUE SE LE ENVIO => SEE WHAT WAS SENT
Lo que se le envió a la IA => What was sent to the AI
Tus notas se traducen primero al inglés y luego la IA escribe el resumen en inglés. => Your notes are first translated into English, then the AI writes the summary in English.
Tus notas se traducen primero al español y luego la IA escribe el resumen en español. => Your notes are first translated into Spanish, then the AI writes the summary in Spanish.
Pulsa DESCARGAR y se baja solo el modelo recomendado (Gemma 4 E2B, unos 2,6 GB, bueno en español). También puedes pegar el enlace de otro. => Tap DOWNLOAD and the recommended model (Gemma 4 E2B, about 2.6 GB, good in Spanish) downloads by itself. You can also paste the link of another one.
El modelo recomendado (Gemma 4 E2B, unos 2,6 GB, bueno en español) se baja solo cuando tengas WiFi. También puedes descargarlo ahora con datos (te lo pregunta antes) o pegar el enlace de otro. => The recommended model (Gemma 4 E2B, about 2.6 GB, good in Spanish) downloads by itself when you're on WiFi. You can also download it now with mobile data (it asks first) or paste the link of another one.
Usar el recomendado (Gemma 4 E2B) => Use the recommended one (Gemma 4 E2B)
El modelo ocupa unos => The model is about
¿Lo descargo ahora con tus datos o espero a que tengas WiFi? => Download it now with your data or wait until you're on WiFi?
Escribir hoy => Write today
ESTE MODELO FUNCIONA MEJOR EN => THIS MODEL WORKS BETTER IN
ESCRITO EN ESPAÑOL Y TRADUCIDO => WRITTEN IN SPANISH AND TRANSLATED
ESCRITO EN INGLES Y TRADUCIDO => WRITTEN IN ENGLISH AND TRANSLATED
TRADUCIENDO EL RESUMEN AL INGLES… => TRANSLATING THE SUMMARY INTO ENGLISH…
TRADUCIENDO EL RESUMEN AL ESPAÑOL… => TRANSLATING THE SUMMARY INTO SPANISH…
Lo que escribió antes de traducirlo => What it wrote before translating
Día anterior => Previous day
Día siguiente => Next day
Estás escribiendo => You are writing
Toca > para avanzar o VOLVER A HOY. => Tap > to go forward or BACK TO TODAY.
¿TE FALTA AYER? => MISSING YESTERDAY?
ESCRIBIR => WRITE
Toca un mes para verlo => Tap a month to see it
Toca un día para escribirlo o cambiarlo => Tap a day to write or change it
Pegar => Paste
Copiar => Copy
Copiado => Copied
Borrar todo => Clear all
No hay nada copiado para pegar => There is nothing copied to paste
Diario pendiente => Pending diary
ANIMO => MOOD
Toca hasta tu carita de hoy, de mal a genial. Se apunta en el diario y por la noche te recuerda añadir el resto. => Tap until you reach today's face, from bad to great. It goes into the diary and at night it reminds you to add the rest.
¿COMO ESTAS? => HOW ARE YOU?
Hoy te has sentido => Today you felt
Añade algo por lo que estar agradecido, algo que podrías haber mejorado y algo que quieres conseguir. => Add something to be grateful for, something you could have done better and something you want to achieve.
DIARIO => DIARY
DIARIO DE BIENESTAR => WELLBEING DIARY
ESCRIBIR HOY => WRITE TODAY
Cada día: cómo te has sentido, algo por lo que estar agradecido, algo a mejorar y algo que quieres conseguir. Con resumen de la semana, el mes y el año. También lo encuentras al buscar «diario» y puedes fijarlo en inicio. => Every day: how you felt, something to be grateful for, something to improve and something you want to achieve. With a summary of the week, month and year. You can also find it by searching "diary" and pin it to home.
HOY => TODAY
AYER => YESTERDAY
¿COMO TE HAS SENTIDO? => HOW DID YOU FEEL?
MAL => BAD
REGULAR => SO-SO
NORMAL => OKAY
BIEN => GOOD
GENIAL => GREAT
ALGO POR LO QUE ESTAR AGRADECIDO => SOMETHING TO BE GRATEFUL FOR
ALGO QUE PODRIA HABER MEJORADO => SOMETHING I COULD HAVE DONE BETTER
ALGO QUE QUIERO CONSEGUIR => SOMETHING I WANT TO ACHIEVE
GUARDAR EL DIA => SAVE THE DAY
VOLVER A HOY => BACK TO TODAY
RESUMEN => SUMMARY
SEMANA => WEEK
MES => MONTH
AÑO => YEAR
DIAS ANTERIORES => PREVIOUS DAYS
AVISO => REMINDER
AVISO AL FINAL DEL DIA => END OF DAY REMINDER
Te recuerda apuntar el día. Los domingos, a final de mes y de año te avisa de que ya tienes el resumen. => Reminds you to write down your day. On Sundays, at the end of the month and of the year it tells you your summary is ready.
Todo se guarda solo en este móvil. => Everything is saved only on this phone.
Escribe aquí… => Write here…
Elige primero cómo te has sentido => First choose how you felt
Día guardado => Day saved
No avisar => No reminder
Aviso al final del día => End of day reminder
Aún no hay días apuntados en este periodo. => No days written in this period yet.
MEDIA => AVERAGE
media => average
* DE * DIAS APUNTADOS => * OF * DAYS WRITTEN
* DIAS BUENOS => * GOOD DAYS
MEJOR DIA => BEST DAY
COSAS BUENAS QUE PASARON => GOOD THINGS THAT HAPPENED
LO QUE QUERIAS CONSEGUIR => WHAT YOU WANTED TO ACHIEVE
PARA SEGUIR MEJORANDO => TO KEEP IMPROVING
Diario de bienestar => Wellbeing diary
¿Qué tal ha ido hoy? => How did today go?
Ya tienes el resumen de * => Your summary of * is ready
tu semana => your week
tu mes => your month
tu año => your year
Apunta tu día y mira el resumen de *. => Write down your day and see the summary of *.
Cómo te has sentido, algo por lo que estar agradecido, algo a mejorar y algo que quieres conseguir. => How you felt, something to be grateful for, something to improve and something you want to achieve.
* días apuntados => * days written
* cosas buenas => * good things
DICTADO POR VOZ => VOICE TYPING
Micrófono a la derecha de la barra de sugerencias: tócalo y habla, el texto va saliendo mientras hablas. Usa el reconocimiento de voz del móvil (el de Google). La primera vez pide permiso para el micrófono. => Microphone at the right of the suggestion bar: tap it and talk, the text appears as you speak. It uses the phone's speech recognition (Google's). The first time it asks for microphone permission.
HABLA AHORA => SPEAK NOW
UN MOMENTO => ONE MOMENT
NO TE HE OIDO => I DIDN'T HEAR YOU
SIN CONEXION => NO CONNECTION
FALTA PERMISO DEL MICRO => MICROPHONE PERMISSION MISSING
VOZ NO DISPONIBLE => VOICE NOT AVAILABLE
Este móvil no tiene reconocimiento de voz. Instala o activa la app de Google. => This phone has no speech recognition. Install or enable the Google app.
Listo: toca el micrófono del teclado y habla => Done: tap the keyboard's microphone and talk
Sin el micrófono no se puede dictar => Without the microphone you can't dictate
libre => free
version.txt sin número => version.txt has no number
ERROR => ERROR
* de * => * of *
* hoy => * today
Ninguna app usada todavía hoy => No apps used yet today
ESPECIALES => SPECIAL
BIENESTAR => WELLBEING
HOY => TODAY
* / * MIN => * / * MIN
BLOQUEO => BLOCKING
BLOQUEO DE APPS => APP BLOCKING
APAGAR EL BLOQUEO => TURN OFF BLOCKING
FALTAN PERMISOS => PERMISSIONS MISSING
MIRA ABAJO => SEE BELOW
LIMITE DIARIO => DAILY LIMIT
SUMA DE TODAS => ALL APPS COMBINED
Límite diario (suma de todas las apps) => Daily limit (all apps combined)
SUBIR EL LIMITE A * MIN => RAISE THE LIMIT TO * MIN
Suma el tiempo de todas las apps (menos las libres). Al pasarlo no se cierra nada: cada vez que enciendes la pantalla, la primera app que abras pide 3 problemas sencillos (cuentas de dos cifras o mate en 1). => Adds up the time of all apps (except free ones). Going over it closes nothing: every time you turn on the screen, the first app you open asks for 3 simple problems (two-digit sums or mate in 1).
PAUSA CADA => BREAK EVERY
PAUSA CADA * MIN => BREAK EVERY * MIN
Pausa con problemas cada… => Problem break every…
* min de uso => * min of use
Cuenta el uso de cada app sumando todos los ratos del día, aunque la cierres y vuelvas más tarde. Al llegar a * min de uso pide 3 problemas, y al resolverlos vuelve a contar desde cero. Cada día empieza de cero. => Counts each app's use by adding up all its moments during the day, even if you close it and come back later. When it reaches * min of use it asks for 3 problems, and once solved it starts counting from zero again. Every day starts from zero.
PROBLEMAS => PROBLEMS
MIXTO => MIXED
Mixto => Mixed
MATEMATICAS => MATHS
Matemáticas => Maths
AJEDREZ => CHESS
MATE EN 2 => MATE IN 2
Ajedrez (mate en 2) => Chess (mate in 2)
Tipo de problemas => Type of problems
BLOQUEOS ESPECIALES => SPECIAL LIMITS
NINGUNO · AÑADIR > => NONE · ADD >
NINGUNO => NONE
Tiempo propio para apps concretas: por ejemplo 5 min a Google y 1 hora a YouTube. => Separate time for specific apps: for example 5 min for Google and 1 hour for YouTube.
APPS LIBRES => FREE APPS
Cuentan todas las apps menos estas. Liberar una cuesta 3 problemas. => All apps count except these. Freeing one costs 3 problems.
BLOQUEAR => BLOCK
LIBERAR UNA APP => FREE AN APP
+ ELEGIR => + CHOOSE
Liberar para siempre… => Free forever…
LIBERAR * => FREE *
PERMISOS => PERMISSIONS
ACCESO A USO => USAGE ACCESS
MOSTRAR ENCIMA DE APPS => DISPLAY OVER APPS
¿SALE GRIS O NO TE DEJA? => GREYED OUT OR NOT ALLOWED?
SOLUCIONARLO => FIX IT
AVISO EN NOTIFICACIONES => NOTIFICATION
Punto, el teléfono y los ajustes nunca se bloquean, para poder llamar en una emergencia. Tampoco Android Auto, los mapas ni los navegadores, y en modo coche no salta ningún reto. Bajar el límite o la pausa es gratis; subirlos cuesta 3 problemas (5 si hoy ya te pasaste). Apagar el bloqueo cuesta 5. => Punto, the phone app and settings are never blocked, so you can always call in an emergency. Neither are Android Auto, maps or navigation apps, and no challenge appears in car mode. Lowering the limit or the break is free; raising them costs 3 problems (5 if you already went over today). Turning blocking off costs 5.
Minutos al día para cada app, por separado: si gastas los de una, las demás siguen abiertas. Al acabarse, solo esa app se cierra hasta mañana. El límite diario general cuenta aparte. => Minutes per day for each app, separately: if you use up one app's time, the others stay open. When it runs out, only that app closes until tomorrow. The general daily limit counts separately.
Activa el bloqueo de apps para que estos temporizadores cuenten. => Turn on app blocking for these timers to count.
* · HOY * MIN => * · TODAY * MIN
* al día => * a day
Quitar el límite => Remove the limit
SE QUITARA * => * WILL BE REMOVED
AÑADIR APP => ADD APP
¿Qué app? => Which app?
GUARDAR CAMBIOS => SAVE CHANGES
3 PROBLEMAS PARA TODO => 3 PROBLEMS FOR EVERYTHING
CAMBIAR LOS LIMITES DE APPS => CHANGE APP LIMITS
DESCARTAR CAMBIOS => DISCARD CHANGES
Añadir apps o bajar su tiempo es gratis. Subirlo o quitarlo cuesta 3 problemas, una sola vez para todos los cambios al guardar. => Adding apps or lowering their time is free. Raising or removing it costs 3 problems, just once for all changes when you save.
1 · Reinstalar Punto desde Punto (recomendado) => 1 · Reinstall Punto from Punto (recommended)
2 · Permitir ajustes restringidos (⋮ en la ficha de Punto) => 2 · Allow restricted settings (⋮ on Punto's app info)
Android bloquea el permiso => Android blocks the permission
Pasa porque Punto se instaló desde un archivo APK. Si Punto se reinstala a sí mismo (misma versión, se conservan tus ajustes), Android lo trata como instalado desde una tienda y deja activar los permisos. Tienes que permitir que Punto instale apps cuando te lo pida. => This happens because Punto was installed from an APK file. If Punto reinstalls itself (same version, your settings are kept), Android treats it as installed from a store and lets you turn on the permissions. You have to allow Punto to install apps when asked.
Permite a Punto instalar apps, vuelve y pulsa otra vez => Allow Punto to install apps, come back and tap again
Toca ⋮ arriba a la derecha › «Permitir ajustes restringidos». Luego vuelve y activa los permisos. => Tap ⋮ at the top right › "Allow restricted settings". Then come back and turn on the permissions.

LIMITE DE ESTA APP => LIMIT FOR THIS APP
HOY YA HAS LLEGADO => LIMIT REACHED TODAY
VUELVE MAÑANA => COME BACK TOMORROW
PUNTO, TELEFONO Y AJUSTES SIGUEN LIBRES => PUNTO, PHONE AND SETTINGS STAY FREE
MOVIL BLOQUEADO => PHONE LOCKED
RESUELVE * => SOLVE *
PASASTE TU LIMITE DE * DE HOY => YOU PASSED TODAY'S * LIMIT
PAUSA · * MIN => BREAK · * MIN
PAUSA => BREAK
RESUELVE * PARA SEGUIR => SOLVE * TO CONTINUE
CONFIRMAR CAMBIO => CONFIRM CHANGE
RESUELVE * PROBLEMAS => SOLVE * PROBLEMS
* PROBLEMAS => * PROBLEMS
1 PROBLEMA => 1 PROBLEM
PISTA => HINT
PREPARANDO EL TABLERO => PREPARING THE BOARD
CALCULA => CALCULATE
MATE EN * => MATE IN *
MUEVEN BLANCAS => WHITE TO MOVE
NO ERA * => IT WASN'T *
OTRO => ANOTHER
JAQUE MATE => CHECKMATE
NO ES MATE => NOT MATE
RESPONDE EL RIVAL => OPPONENT REPLIES
AHOGADO => STALEMATE
YA NO HAY MATE => NO MATE LEFT
SE ESCAPO => IT ESCAPED
AHORA => NOW
DA MATE => GIVE MATE
BIEN => CORRECT
MUEVE ESTA PIEZA => MOVE THIS PIECE
DA MATE CON ESTA => MATE WITH THIS ONE
SUMA LAS DECENAS => ADD THE TENS
RESTA LAS DECENAS => SUBTRACT THE TENS
DECENAS Y UNIDADES => TENS AND UNITS
PRUEBA CON EL 10 => TRY WITH 10
QUITA * Y LUEGO * => TAKE AWAY * THEN *
* × * Y AÑADE 0 => * × * AND ADD 0
* × * MAS * × * => * × * PLUS * × *
PRUEBA CON * × 10 => TRY * × 10
PRIMERO * => FIRST *

MUSICA => MUSIC
ESPACIO => SPACE
MAR => SEA
MONTAÑA => MOUNTAINS
CIUDAD => CITY
NATURALEZA => NATURE
GEOMETRICO => GEOMETRIC
AMOR => LOVE
INFORMATICA => COMPUTERS
VIDEOJUEGOS => VIDEO GAMES
ANIMALES => ANIMALS
LLAMA => LLAMA
GATO => CAT
PERRO => DOG
CIERVO => DEER
PAJAROS => BIRDS
PECES => FISH
BUHO => OWL
BALLENA => WHALE
CONEJO => RABBIT
TORTUGA => TURTLE
FOTO => PHOTO
JUEGO DE LA VIDA => GAME OF LIFE
CREADO => CUSTOM

nave pequeña que avanza en diagonal => small ship that moves diagonally
nave que cruza en horizontal => ship that crosses horizontally
oscilador grande (late cada 3 pasos) => big oscillator (beats every 3 steps)
crece mucho durante un buen rato => grows a lot for quite a while
caótica: tarda en calmarse => chaotic: takes a while to settle
oscilador alargado (15 pasos) => long oscillator (15 steps)
PLANEADOR => GLIDER
NAVE => SPACESHIP
PULSAR => PULSAR
BELLOTA => ACORN
R PENTOMINO => R-PENTOMINO
PENTADECATLON => PENTADECATHLON
TOCA O ARRASTRA PARA DAR VIDA A LAS CASILLAS. CADA PUNTO VIVO CON 2 O 3 VECINOS SIGUE VIVO; UNO MUERTO CON 3 NACE. CON + ARRASTRA LA FIGURA A SU SITIO Y SUELTA. => TAP OR DRAG TO BRING CELLS TO LIFE. EACH LIVE DOT WITH 2 OR 3 NEIGHBOURS STAYS ALIVE; A DEAD ONE WITH 3 IS BORN. WITH + DRAG THE FIGURE TO ITS PLACE AND LET GO.
PROBAR => TRY
AZAR => RANDOM
PONER AQUÍ => PLACE HERE
USAR DE FONDO => USE AS WALLPAPER
Figura para añadir => Figure to add
Enciende alguna casilla primero => Turn on some cells first
PARAR => STOP
Juego de la vida puesto de fondo => Game of Life set as wallpaper
No queda sitio libre para la figura => There's no free space left for the figure
+ FIGURA => + FIGURE

Ajustes de Punto => Punto settings
Salir del launcher => Exit the launcher
NUEVA VERSION * => NEW VERSION *
HACER PUNTO EL LAUNCHER => MAKE PUNTO THE LAUNCHER
USAR TECLADO DE PUNTOS => USE THE DOT KEYBOARD
No encuentro una app del tiempo. Elígela en Ajustes. => I can't find a weather app. Choose one in Settings.
Juguetes de puntos => Dot toys
ESCRIBE PARA BUSCAR => TYPE TO SEARCH
MANTEN PULSADO PARA FIJAR => LONG PRESS TO PIN
Añadir acceso => Add shortcut
ELIGE LA APP PARA INICIO => CHOOSE THE APP FOR HOME
SIN RESULTADOS => NO RESULTS
ABRIENDO * => OPENING *
FIJAR * => PIN *
INTRO = * => ENTER = *
Juguete de puntos => Dot toy
Quitar de inicio => Remove from home
Elige tu mascota => Choose your pet
* en inicio => * on home
Fijar en inicio => Pin to home
Inicio ya tiene * apps. Quita una o sube el número en Ajustes. => Home already has * apps. Remove one or raise the number in Settings.
Usar al deslizar ← => Use for swipe ←
Deslizar ← abre * => Swipe ← opens *
Usar al deslizar → => Use for swipe →
Deslizar → abre * => Swipe → opens *
Información de la app => App info
La app ya no está instalada => The app is no longer installed
Elige qué app abrir en Ajustes › Deslizar => Choose which app to open in Settings › Swipe
Abrir * => Open *
Cambiar launcher predeterminado => Change default launcher
Ajustes del móvil => Phone settings
Salir de Punto => Exit Punto
GUAU GUAU => WOOF WOOF
MIAU => MEOW
SNIF SNIF => SNIFF SNIFF
PIO PIO => TWEET TWEET
BEEE => BAAA
CUAAAC => QUAAACK
A-Z => A-Z
RECIENTES => RECENT
TIPO => TYPE
JUEGOS => GAMES
MUSICA Y AUDIO => MUSIC & AUDIO
VIDEO => VIDEO
FOTOS Y CAMARA => PHOTOS & CAMERA
SOCIAL Y MENSAJES => SOCIAL & MESSAGING
NOTICIAS Y LECTURA => NEWS & READING
MAPAS Y VIAJES => MAPS & TRAVEL
PRODUCTIVIDAD => PRODUCTIVITY
COMPRAS => SHOPPING
BANCOS Y DINERO => BANKING & MONEY
SALUD Y DEPORTE => HEALTH & FITNESS
HERRAMIENTAS => TOOLS
SISTEMA => SYSTEM
OTRAS => OTHER

LAUNCHER PREDETERMINADO => DEFAULT LAUNCHER
Hace que el botón de inicio del móvil abra Punto. => Makes the phone's home button open Punto.
PANTALLA => DISPLAY
FONDO, LETRA, MASCOTA, TIEMPO Y APPS EN INICIO => WALLPAPER, TEXT, PET, WEATHER AND HOME APPS
FONDO => WALLPAPER
Colores y dibujo de puntos del fondo. => Colours and dot pattern of the wallpaper.
CREAR FONDO => CREATE WALLPAPER
TEMAS O FOTO => THEMES OR PHOTO
Elige temas (musica, espacio, mar...) y colores y Punto dibuja un fondo original. Tambien convierte tus fotos en puntos. => Choose themes (music, space, sea...) and colours and Punto draws an original wallpaper. It also turns your photos into dots.
PEQUEÑA => SMALL
NORMAL => NORMAL
GRANDE => LARGE
ENORME => HUGE
TAMAÑO DE LETRA => TEXT SIZE
Tamaño de letra => Text size
Agranda o reduce los textos de inicio y de ajustes. En normal los puntos encajan justo con los del fondo. => Makes the text on home and settings bigger or smaller. On normal, the dots line up exactly with the wallpaper's.
JUGUETES DE PUNTOS => DOT TOYS
Circulo de puntos en inicio, como el de los Nothing: cara o cruz, dado, bola magica, caritas, botella, reloj, bateria... Toca para jugar, manten pulsado para cambiar. => Dot circle on home, like Nothing's: heads or tails, dice, magic ball, faces, bottle, clock, battery... Tap to play, long press to change.
MASCOTA => PET
El animalito del juguete MASCOTA (el perro es un shiba inu). Parpadea, se duerme de noche y salta si lo tocas. => The little animal of the PET toy (the dog is a shiba inu). It blinks, sleeps at night and jumps when you tap it.
DIBUJAR => DRAW
Fondo especial: tocas las casillas que empiezan vivas y el fondo simula el juego de la vida de Conway en tiempo real. Si todo muere o se para, vuelve a empezar. => Special wallpaper: tap the cells that start alive and the wallpaper runs Conway's Game of Life in real time. If everything dies or stops, it starts again.
AL TOCARLA => WHEN TAPPED
AL TOCARLA Y AL SALUDAR => WHEN TAPPED AND GREETING
SONIDO DE LA MASCOTA => PET SOUND
Ladra, maulla, pia... segun el animal. Solo suena con el movil en modo sonido, nunca en silencio ni vibracion. Al desbloquear siempre te saluda contenta. => Barks, meows, tweets... depending on the animal. It only makes sound with the phone in sound mode, never on silent or vibrate. When you unlock, it always greets you happily.
Sonido de la mascota => Pet sound
Nunca => Never
Al tocarla => When tapped
Al tocarla y al saludarte al desbloquear => When tapped and when greeting you on unlock
BOTON DE AJUSTES EN INICIO => SETTINGS BUTTON ON HOME
Los tres puntos rojos de abajo. Si los quitas, la única forma de entrar a ajustes es mantener pulsado un hueco vacío de la pantalla de inicio (funciona siempre, también con los puntos puestos). => The three red dots at the bottom. If you remove them, the only way into settings is to long press an empty spot on the home screen (this always works, also with the dots shown).
FONDO ANIMADO => ANIMATED WALLPAPER
El dibujo del fondo se mueve despacio. Gasta algo más de batería. => The wallpaper moves slowly. Uses a bit more battery.
FONDO EN EL SISTEMA => SYSTEM WALLPAPER
Pone el mismo fondo en la pantalla de bloqueo y detrás de las apps. Con el fondo animado encendido también se mueve allí (Android pide confirmarlo una vez). => Sets the same wallpaper on the lock screen and behind apps. With the animated wallpaper on, it moves there too (Android asks you to confirm once).
TIEMPO EN EL FONDO => WEATHER ON WALLPAPER
FALTA UBICACION => LOCATION MISSING
Muestra el tiempo de tu zona con un icono animado de puntos. Necesita la ubicación aproximada. => Shows your local weather with an animated dot icon. Needs approximate location.
AL TOCAR EL TIEMPO => WHEN TAPPING THE WEATHER
App que se abre al tocar el tiempo. En automático usa la del tiempo de tu móvil (Nothing, Pixel, Samsung, Xiaomi…). => App that opens when you tap the weather. On automatic it uses your phone's weather app (Nothing, Pixel, Samsung, Xiaomi…).
Al tocar el tiempo abrir… => When tapping the weather open…
La del tiempo del móvil (automático) => The phone's weather app (automatic)
APPS EN INICIO => HOME APPS
Cuántas apps fijadas caben en la pantalla de inicio. => How many pinned apps fit on the home screen.
Apps en inicio => Home apps
LADO => SIDE
IZQUIERDA => LEFT
CENTRO => CENTRE
DERECHA => RIGHT
Hacia dónde se alinean la hora y las apps. => Where the clock and apps are aligned.
Lado de las apps => Apps side
PUNTOS APAGADOS HORA => UNLIT CLOCK DOTS
Deja ver tenues los puntos apagados de los números de la hora, como un panel de LEDs. => Shows the unlit dots of the clock digits faintly, like an LED panel.
BUSCADOR => SEARCH
ABRIR SOLA, TECLADO AL VOLVER, NOMBRES Y ETIQUETAS => AUTO-OPEN, KEYBOARD ON RETURN, NAMES AND TAGS
ABRIR SOLA SI SOLO HAY UNA => AUTO-OPEN IF ONLY ONE MATCHES
Al buscar, si lo que escribes solo encaja con una app, se abre sola sin pulsar nada. => When searching, if what you type only matches one app, it opens by itself without tapping anything.
TECLADO AL VOLVER => KEYBOARD ON RETURN
Cada vez que vuelves a inicio se abre el teclado para buscar directamente. => Every time you go back home, the keyboard opens so you can search right away.
NOMBRES Y ETIQUETAS => NAMES AND TAGS
NINGUNA · TOCA => NONE · TAP
* NOMBRES · * ETIQUETAS => * NAMES · * TAGS
Cambia el nombre de una app o ponle palabras para encontrarla (p. ej. «banco» para la app de tu banco). También manteniendo pulsada una app. => Rename an app or give it words to find it by (e.g. "bank" for your bank's app). Also by long pressing an app.
TECLADO => KEYBOARD
TECLADO DE PUNTOS EN TODO EL MOVIL, SUGERENCIAS Y CORRECTOR => DOT KEYBOARD ACROSS THE PHONE, SUGGESTIONS AND AUTOCORRECT
TECLADO EN TODO EL MOVIL => KEYBOARD ACROSS THE PHONE
PASO 2 · ELEGIRLO => STEP 2 · CHOOSE IT
Usa el teclado de puntos de Punto también en el resto de apps. => Use Punto's dot keyboard in all other apps too.
SUGERENCIAS => SUGGESTIONS
Tres palabras encima de las teclas: la que estás escribiendo terminada, corregida o la siguiente que sueles poner. Usa el corrector del móvil (el de Google si lo tienes) y aprende de lo que escribes, solo en este móvil. => Three words above the keys: the one you're typing completed, corrected, or the next one you usually write. Uses the phone's spell checker (Google's if you have it) and learns from what you type, only on this phone.
CORRECTOR AUTOMATICO => AUTOCORRECT
Al pulsar espacio corrige la palabra si está mal escrita y pone las tildes que faltan. Si no la querías, borra justo después y vuelve a lo que escribiste. => When you press space it fixes the word if it's misspelled and adds missing accents. If you didn't want it, press backspace right after and you get back what you typed.
CORRECTOR DE GOOGLE => GOOGLE SPELL CHECKER
El teclado de puntos usa el corrector ortográfico del sistema, el mismo que usa Google, para corregir y sugerir. Tócalo para abrir los ajustes del móvil y activarlo (Corrector ortográfico · Google). => The dot keyboard uses the system spell checker, the same one Google uses, to correct and suggest. Tap to open the phone's settings and turn it on (Spell checker · Google).
OLVIDAR PALABRAS => FORGET WORDS
Borra las palabras que el teclado ha aprendido de lo que escribes. => Deletes the words the keyboard has learned from your typing.
Palabras aprendidas borradas => Learned words deleted
HOY * DE * MIN => TODAY * OF * MIN
* · LIMITE DIARIO, PAUSAS Y TEMPORIZADORES POR APP => * · DAILY LIMIT, BREAKS AND PER-APP TIMERS
LIMITE DIARIO, PAUSAS Y TEMPORIZADORES POR APP => DAILY LIMIT, BREAKS AND PER-APP TIMERS
GESTOS => GESTURES
QUE ABRE DESLIZAR O TOCAR LA HORA => WHAT SWIPING OR TAPPING THE CLOCK OPENS
DESLIZAR < => SWIPE <
App que se abre al deslizar el dedo hacia la izquierda en inicio. => App that opens when you swipe left on home.
Deslizar a la izquierda abre… => Swipe left opens…
DESLIZAR => SWIPE
App que se abre al deslizar el dedo hacia la derecha en inicio. => App that opens when you swipe right on home.
Deslizar a la derecha abre… => Swipe right opens…
TOCAR LA HORA => TAP THE CLOCK
App que se abre al tocar la hora. En automático usa el reloj de tu móvil. => App that opens when you tap the clock. On automatic it uses your phone's clock.
Al tocar la hora abrir… => When tapping the clock open…
Reloj del sistema (automático) => System clock (automatic)
ACTUALIZACIONES => UPDATES
BUSCAR E INSTALAR VERSIONES NUEVAS => FIND AND INSTALL NEW VERSIONS
ACTUALIZAR SOLO => AUTO-UPDATE
Si hay versión nueva se instala sola al volver a inicio. Si no, te avisa y tú decides. => If there's a new version it installs itself when you go back home. Otherwise it lets you know and you decide.
PERMISO PARA INSTALAR => PERMISSION TO INSTALL
Android tiene que dejar a Punto instalar sus propias actualizaciones. => Android has to let Punto install its own updates.
DESDE GITHUB => FROM GITHUB
SIN CONFIGURAR · TOCA => NOT SET · TAP
Repositorio del que se descargan las versiones nuevas. => Repository new versions are downloaded from.
EMERGENCIA => EMERGENCY
OTRO LAUNCHER Y AJUSTES DEL MOVIL => ANOTHER LAUNCHER AND PHONE SETTINGS
SALIR DEL LAUNCHER => EXIT THE LAUNCHER
OTRO LAUNCHER => ANOTHER LAUNCHER
Por si algo falla: abre otro launcher o cambia el predeterminado. => In case something goes wrong: open another launcher or change the default one.
AJUSTES DEL MOVIL => PHONE SETTINGS
Abre los ajustes de Android. => Opens Android settings.
MANTEN PULSADA UNA APP: FIJAR, RENOMBRAR, ETIQUETAS => LONG PRESS AN APP: PIN, RENAME, TAGS
ESCRIBE SALIR PARA ESTE MENU => TYPE EXIT FOR THIS MENU
Repositorio de GitHub => GitHub repository
Punto se actualizará con descargar/punto.apk de este repositorio (tiene que ser público). => Punto will update with descargar/punto.apk from this repository (it must be public).
usuario/repositorio => user/repository
NUEVA => NEW
AL DIA => UP TO DATE
VERSION NUEVA => NEW VERSION
ACTUALIZAR PUNTO => UPDATE PUNTO
INSTALAR * => INSTALL *
BUSCAR · TIENES * => CHECK · YOU HAVE *
Busca en GitHub la última versión y la instala encima. Se conservan todos tus ajustes, apps fijadas, nombres, etiquetas y fondo. => Looks for the latest version on GitHub and installs it on top. All your settings, pinned apps, names, tags and wallpaper are kept.
NO INSTALADA => NOT INSTALLED
Sin ubicación no puedo saber el tiempo de tu zona => Without location I can't know your local weather
Teclado de puntos activado en todo el móvil => Dot keyboard turned on across the phone
Activa «Punto · teclado» y vuelve atrás => Turn on "Punto · teclado" and go back

Fondo puesto también en el sistema => Wallpaper also set on the system
Pulsa «Establecer fondo» (inicio y bloqueo) para tenerlo animado => Tap "Set wallpaper" (home and lock screen) to have it animated
Fondo aplicado también al sistema => Wallpaper also applied to the system
No se pudo cambiar el fondo del sistema => Couldn't change the system wallpaper
NUEVA VERSION * · TOCA => NEW VERSION * · TAP
Nueva versión de Punto: * => New version of Punto: *
Toca para actualizar => Tap to update
Escribe primero el repositorio (usuario/repositorio) => Type the repository first (user/repository)
Permite a Punto instalar apps y vuelve a pulsar => Allow Punto to install apps and tap again
Ya estoy buscando… => Already checking…
Buscando en GitHub… => Checking GitHub…
AL DIA · VERSION * => UP TO DATE · VERSION *
Ya tienes la última versión => You already have the latest version
DESCARGANDO VERSION * => DOWNLOADING VERSION *
Reinstalando Punto *… => Reinstalling Punto *…
Descargando la versión *… => Downloading version *…
INSTALANDO VERSION * => INSTALLING VERSION *
No encuentro descargar/version.txt en * (¿es público?) => Can't find descargar/version.txt in * (is it public?)
No pude actualizar: * => Couldn't update: *
No se pudo instalar la actualización: * => Couldn't install the update: *

FONDOS => WALLPAPERS
CREAR FONDO NUEVO => CREATE NEW WALLPAPER
* FONDOS · * TONOS => * WALLPAPERS · * COLOURS
ELIGE UNO O DOS TEMAS Y LOS COLORES. CADA VEZ QUE PULSES OTRA VERSION SALE UNA FIGURA DISTINTA. TAMBIEN PUEDES USAR UNA FOTO TUYA. => CHOOSE ONE OR TWO THEMES AND THE COLOURS. EVERY TIME YOU TAP ANOTHER VERSION YOU GET A DIFFERENT FIGURE. YOU CAN ALSO USE ONE OF YOUR PHOTOS.
INVERTIDA => INVERTED
VOLVER A TEMAS => BACK TO THEMES
OTRA VERSION => ANOTHER VERSION
TEMAS · HASTA DOS => THEMES · UP TO TWO
COLORES => COLOURS
SUBIR UNA FOTO => UPLOAD A PHOTO
CAMBIAR FOTO => CHANGE PHOTO
INVERTIR => INVERT
SE RECORTA A LA PANTALLA Y SE CONVIERTE EN PUNTOS: LO CLARO SE ENCIENDE. INVERTIR HACE LO CONTRARIO. => IT'S CROPPED TO THE SCREEN AND TURNED INTO DOTS: BRIGHT AREAS LIGHT UP. INVERT DOES THE OPPOSITE.
ESPECIAL => SPECIAL
DIBUJAS LAS CASILLAS VIVAS Y EL FONDO LAS SIMULA EN TIEMPO REAL. => YOU DRAW THE LIVE CELLS AND THE WALLPAPER SIMULATES THEM IN REAL TIME.
MOVIMIENTO => MOTION
EXPORTAR => EXPORT
GUARDAR IMAGEN => SAVE IMAGE
GUARDAR GIF ANIMADO => SAVE ANIMATED GIF
LO GUARDA EN TU GALERIA (CARPETA PUNTO) Y TE DEJA ENVIARLO PARA USARLO EN OTRO MOVIL, TABLET U ORDENADOR. LA IMAGEN VA A LA MEDIDA DE TU PANTALLA; EL GIF SON * SEGUNDOS EN MOVIMIENTO QUE SE REPITEN. => SAVES IT TO YOUR GALLERY (PUNTO FOLDER) AND LETS YOU SEND IT TO USE ON ANOTHER PHONE, TABLET OR COMPUTER. THE IMAGE FITS YOUR SCREEN SIZE; THE GIF IS * SECONDS OF LOOPING MOTION.
USAR ESTE FONDO => USE THIS WALLPAPER
Fondo puesto => Wallpaper set
Espera, aún lo estoy guardando => Wait, I'm still saving it
Creando el GIF… tarda unos segundos => Creating the GIF… it takes a few seconds
Guardando la imagen… => Saving the image…
No he podido guardarlo => Couldn't save it
Guardado en la galería, carpeta Punto => Saved to the gallery, Punto folder
Enviar fondo => Send wallpaper
No encuentro un selector de fotos => Can't find a photo picker
Pasando la foto a puntos… => Turning the photo into dots…
No he podido leer esa foto => Couldn't read that photo

NEGRO => BLACK
NEGRO · ROJO => BLACK · RED
NEGRO · TODO ROJO => BLACK · ALL RED
CARBON => CHARCOAL
GRAFITO => GRAPHITE
GRAFITO · ROJO => GRAPHITE · RED
ACERO => STEEL
NIEBLA => FOG
NIEBLA · ROJO => FOG · RED
BLANCO => WHITE
BLANCO · ROJO => WHITE · RED
BLANCO · TODO ROJO => WHITE · ALL RED
ROJO => RED
TODO ROJO => ALL RED
LISO => PLAIN
REJILLA => GRID
DEGRADADO => GRADIENT
CENIT => ZENITH
DIAGONAL => DIAGONAL
SOL => SUN
ORBE => ORB
LUNA => MOON
PLANETA => PLANET
ANILLOS => RINGS
ONDAS => WAVES
DUNAS => DUNES
BARRAS => BARS
LLUVIA => RAIN
ESTRELLAS => STARS
PULSO => PULSE
ESQUINA => CORNER
CUADRICULA => SQUARES
TABLERO => CHECKERBOARD
DESPEJADO => CLEAR
NUBES Y CLAROS => PARTLY CLOUDY
NUBLADO => CLOUDY
TORMENTA => STORM
NIEVE => SNOW
NIEBLA Y BRUMA => FOG
LLOVIZNA => DRIZZLE
CHUBASCOS => SHOWERS

CARA O CRUZ => HEADS OR TAILS
Toca para lanzar la moneda. => Tap to flip the coin.
DADO => DICE
Toca para tirar el dado. => Tap to roll the dice.
BOLA MAGICA => MAGIC BALL
Piensa una pregunta de si o no y toca. => Think of a yes or no question and tap.
PIEDRA PAPEL TIJERA => ROCK PAPER SCISSORS
Toca y juega contra Punto. => Tap and play against Punto.
CARITAS => FACES
Toca para cambiar de cara. => Tap to change the face.
BOTELLA => BOTTLE
Toca para girar la botella. => Tap to spin the bottle.
RELOJ => CLOCK
Agujas de puntos con segundero rojo. => Dot hands with a red second hand.
BATERIA => BATTERY
Carga que queda, como un vaso lleno. => Remaining charge, like a full glass.
CRONOMETRO => STOPWATCH
Toca: empezar, parar y volver a cero. => Tap: start, stop and reset.
NIVEL => LEVEL
Burbuja para ver si algo esta recto. => Bubble to check if something is level.
Un animalito con emociones: te saluda al desbloquear, reacciona al tocarlo y hace su sonido. => A little animal with feelings: it greets you when you unlock, reacts when tapped and makes its sound.
* — * => * — *
Cara o cruz => Heads or tails
Dado => Dice
Bola magica => Magic ball
Piedra papel tijera => Rock paper scissors
Caritas => Faces
Botella => Bottle
Reloj => Clock
Bateria => Battery
Cronometro => Stopwatch
Nivel => Level
Mascota => Pet
Shiba => Shiba
Gato => Cat
Conejo => Rabbit
Pollito => Chick
Panda => Panda
Pinguino => Penguin
TOCA Y LANZA => TAP AND FLIP
TOCA Y TIRA => TAP AND ROLL
PREGUNTA Y TOCA => ASK AND TAP
TOCA Y JUEGA => TAP AND PLAY
TOCA Y GIRA => TAP AND SPIN
CARA => HEADS
CRUZ => TAILS
PIEDRA => ROCK
PAPEL => PAPER
TIJERA => SCISSORS
TE TOCA => YOUR TURN
* CARGANDO => * CHARGING
* PAUSA => * PAUSED
FELIZ => HAPPY
TE QUIERO => LOVE YOU
JAJAJA => HAHAHA
GUIÑO => WINK
MAREADO => DIZZY
HOLA! => HELLO!
DURMIENDO => SLEEPING
ABURRIDO => BORED
TENGO HAMBRE => I'M HUNGRY
RECTO => LEVEL
SORPRESA => SURPRISED
TRISTE => SAD
ENFADO => ANGRY
DORMIDO => ASLEEP
LENGUA => TONGUE
SEGURO QUE SI => DEFINITELY
NI DE BROMA => NO WAY
QUIZAS => MAYBE
PREGUNTA LUEGO => ASK LATER
TODO APUNTA A SI => SIGNS POINT TO YES
MEJOR NO => BETTER NOT
SIN DUDA => WITHOUT A DOUBT
GANAS => YOU WIN
PIERDES => YOU LOSE
EMPATE => DRAW
"""
}
