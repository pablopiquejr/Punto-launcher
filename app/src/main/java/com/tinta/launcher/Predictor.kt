package com.tinta.launcher

import java.io.File

/**
 * Sugerencias y corrección del teclado de puntos, sin conexión:
 *  - un diccionario básico de español (palabras frecuentes, ordenadas de más a menos usadas),
 *  - las palabras que escribes tú y qué palabra sueles poner detrás de cada una (se guarda solo en el móvil),
 *  - y, si el móvil tiene corrector ortográfico (p. ej. el de Google), sus correcciones (las pasa el teclado).
 */
/** [spanish]: usar el diccionario base en español (con Punto en inglés solo cuenta lo aprendido y el corrector del sistema). */
class Predictor(private val file: File?, spanish: Boolean = true) {
    /** Correcciones del corrector del sistema para una palabra. */
    class Spell(val inDictionary: Boolean, val typo: Boolean, val suggestions: List<String>, val recommended: Boolean = false)

    private val words = HashMap<String, Int>()             // palabra → veces escrita
    private val pairs = HashMap<String, HashMap<String, Int>>() // anterior → (siguiente → veces)
    private val accepted = HashSet<String>()               // palabras que deshiciste al corregirlas: nunca se tocan
    private var loaded = false
    var dirty = false; private set

    // ------------------------------------------------------------------ diccionario base
    private val rank = HashMap<String, Int>()             // palabra → posición en la lista (0 = la más usada)
    private val byFold = HashMap<String, MutableList<String>>()

    // índices para que cada tecla cueste poco: palabras base ordenadas por su forma sin tildes
    // (búsqueda binaria por prefijo) y agrupadas por largo (para buscar erratas de una letra)
    private var sortedFolds = emptyArray<String>()
    private var sortedWords = emptyArray<String>()
    private val foldsByLen = HashMap<Int, ArrayList<String>>()
    private val foldCache = HashMap<String, String>()
    private fun f(w: String) = foldCache.getOrPut(w) { fold(w) }

    init {
        if (spanish) BASE.split(' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, w ->
            if (w !in rank) { rank[w] = i; byFold.getOrPut(fold(w)) { ArrayList() } += w }
        }
        val all = rank.keys.map { fold(it) to it }.sortedBy { it.first }
        sortedFolds = Array(all.size) { all[it].first }
        sortedWords = Array(all.size) { all[it].second }
        for (k in byFold.keys) foldsByLen.getOrPut(k.length) { ArrayList() } += k
    }

    // ------------------------------------------------------------------ aprendizaje
    private var gen = resetGen

    private fun load() {
        if (gen != resetGen) { // se borraron las palabras aprendidas desde Ajustes
            gen = resetGen; words.clear(); pairs.clear(); accepted.clear(); dirty = false; loaded = true; return
        }
        if (loaded) return
        loaded = true
        val f = file ?: return
        if (!f.exists()) return
        try {
            f.forEachLine { line ->
                val p = line.split('\t')
                when {
                    p.size == 3 && p[0] == "w" -> words[p[1]] = p[2].toIntOrNull() ?: 0
                    p.size == 4 && p[0] == "b" -> pairs.getOrPut(p[1]) { HashMap() }[p[2]] = p[3].toIntOrNull() ?: 0
                    p.size == 2 && p[0] == "a" -> accepted += p[1]
                }
            }
        } catch (_: Exception) { }
    }

    fun save() {
        load()
        val f = file ?: return
        if (!dirty) return
        // se guardan las más usadas (como mucho 3000 palabras y 4000 parejas)
        val sb = StringBuilder()
        words.entries.sortedByDescending { it.value }.take(3000).forEach { sb.append("w\t").append(it.key).append('\t').append(it.value).append('\n') }
        pairs.flatMap { (a, m) -> m.map { (b, n) -> Triple(a, b, n) } }.sortedByDescending { it.third }.take(4000)
            .forEach { (a, b, n) -> sb.append("b\t").append(a).append('\t').append(b).append('\t').append(n).append('\n') }
        accepted.take(1000).forEach { sb.append("a\t").append(it).append('\n') }
        try { f.writeText(sb.toString()); dirty = false } catch (_: Exception) { }
    }

    /** Has terminado de escribir [word] (detrás de [prev], si lo hay). */
    fun learn(word: String, prev: String?) {
        load()
        val w = word.lowercase()
        if (!isWord(w)) return
        words[w] = (words[w] ?: 0) + 1
        prev?.lowercase()?.takeIf { isWord(it) }?.let { p -> pairs.getOrPut(p) { HashMap() }.let { it[w] = (it[w] ?: 0) + 1 } }
        dirty = true
    }

    /** Deshiciste una corrección: esa palabra es tuya y no se vuelve a corregir. */
    fun accept(word: String) {
        load()
        val w = word.lowercase()
        accepted += w; words[w] = (words[w] ?: 0) + 3; dirty = true
    }

    // ------------------------------------------------------------------ consultas
    /** ¿Es una palabra conocida (del diccionario, tuya de verdad o aceptada)? */
    fun known(word: String): Boolean {
        load()
        val w = word.lowercase()
        return w in rank || w in accepted || (words[w] ?: 0) >= 2
    }

    /** Palabras que empiezan por [prefix] (sin importar tildes), de más a menos probables. */
    fun complete(prefix: String, prev: String? = null, n: Int = 3): List<String> {
        load()
        val p = fold(prefix)
        if (p.isEmpty()) return emptyList()
        val after = prev?.lowercase()?.let { pairs[it] }
        val score = HashMap<String, Float>()
        fun add(w: String, fw: String) {
            val s = (words[w] ?: 0) * 4f + (after?.get(w) ?: 0) * 12f +
                (rank[w]?.let { 3f * (1f - it / (rank.size + 1f)) } ?: 0f) +
                (if (fw == p) 2f else 0f) // la misma palabra con tilde va primero
            score[w] = maxOf(score[w] ?: 0f, s)
        }
        // palabras base que empiezan por el prefijo: búsqueda binaria en la lista ordenada
        var lo = 0; var hi = sortedFolds.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (sortedFolds[mid] < p) lo = mid + 1 else hi = mid }
        var i = lo
        while (i < sortedFolds.size && sortedFolds[i].startsWith(p)) { add(sortedWords[i], sortedFolds[i]); i++ }
        for (w in words.keys) { val fw = f(w); if (fw.startsWith(p)) add(w, fw) }
        return score.entries.sortedByDescending { it.value }.map { it.key }.take(n)
    }

    /** Palabras que sueles escribir detrás de [prev]. */
    fun next(prev: String?, n: Int = 3): List<String> {
        load()
        val m = prev?.lowercase()?.let { pairs[it] } ?: return emptyList()
        return m.entries.sortedByDescending { it.value }.map { it.key }.take(n)
    }

    /**
     * Corrección automática al terminar [word]: devuelve la palabra corregida (en minúsculas) o null si
     * se deja como está. Solo corrige cuando hay bastante seguridad.
     */
    /**
     * [google]: el corrector del sistema (el de Google) está disponible. Entonces solo decide él: si aún no
     * ha contestado ([spell] null) no se corrige nada todavía (el teclado corrige cuando conteste).
     * Sin él, se usa el diccionario propio: primero tildes que faltan y, si no, erratas de una letra.
     */
    fun autocorrect(word: String, spell: Spell?, google: Boolean = spell != null): String? {
        load()
        val w = word.lowercase()
        if (w.length < 2 || !isWord(w)) return null
        if (word.length > 1 && word.all { it.isUpperCase() }) return null // siglas
        if (w in accepted || (words[w] ?: 0) >= 2) return null // tuya: no se toca
        val fw = f(w)
        if (google) {
            if (spell == null || spell.inDictionary) return null
            val sugs = spell.suggestions.map { it.lowercase() }.filter { ' ' !in it && isWord(it) }
            if (sugs.isEmpty()) return null
            // lo que más falla es la tilde: si Google propone la misma palabra con tilde (dia → día), esa
            sugs.firstOrNull { it != w && fold(it) == fw }?.let { return it }
            if (!(spell.typo || spell.recommended)) return null
            val s0 = sugs[0]
            val max = when { w.length <= 3 -> 1; w.length <= 6 -> 2; else -> 3 }
            return if (distance(fw, fold(s0)) <= max) s0 else null
        }
        if (w in rank) return null
        // tilde o eñe que faltan, cuando sin ellas no es otra palabra: cancion → canción, manana → mañana
        byFold[fw]?.let { same -> return if (same.size == 1 && same[0] != w) same[0] else null }
        // erratas de una letra en palabras largas (nunca cuando la palabra solo difiere en tildes)
        if (w.length < 4) return null
        val cands = ArrayList<String>()
        for (len in w.length - 1..w.length + 1) foldsByLen[len]?.forEach { k -> if (distance(fw, k) == 1) cands += byFold[k]!! }
        for ((lw, n) in words) if (n >= 3 && abs(lw.length - w.length) <= 1 && distance(fw, f(lw)) == 1) cands += lw
        return cands.maxByOrNull { (words[it] ?: 0) * 4f + (rank[it]?.let { r -> 3f * (1f - r / (rank.size + 1f)) } ?: 0f) }
    }

    companion object {
        @Volatile private var resetGen = 0

        /** Borra lo aprendido (archivo y lo que tenga en memoria el teclado). */
        fun forget(f: File) { resetGen++; f.delete() }

        private fun abs(x: Int) = if (x < 0) -x else x

        /** Sin tildes ni diéresis, ñ → n y en minúsculas: para comparar lo que tecleas con el diccionario. */
        fun fold(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                val c = ch.lowercaseChar()
                if (c in '\u0300'..'\u036f') continue // marcas sueltas (texto descompuesto)
                sb.append(when (c) {
                    'á', 'à', 'ä', 'â', 'ã' -> 'a'; 'é', 'è', 'ë', 'ê' -> 'e'; 'í', 'ì', 'ï', 'î' -> 'i'
                    'ó', 'ò', 'ö', 'ô', 'õ' -> 'o'; 'ú', 'ù', 'ü', 'û' -> 'u'; 'ñ' -> 'n'; 'ç' -> 'c'
                    else -> c
                })
            }
            return sb.toString()
        }

        fun isWord(s: String) = s.isNotEmpty() && s.all { it.isLetter() || it == '\'' || it == '-' } && s.any { it.isLetter() }

        /** Distancia de edición (con intercambio de dos letras seguidas como un solo error). */
        fun distance(a: String, b: String): Int {
            val n = a.length; val m = b.length
            if (abs(n - m) > 2) return 3
            val d = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) d[i][0] = i
            for (j in 0..m) d[0][j] = j
            for (i in 1..n) for (j in 1..m) {
                val c = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + c)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
                d[i][j] = v
            }
            return d[n][m]
        }

        /** Pone [w] con las mayúsculas de [like] (Hola → Canción, HOLA → CANCIÓN). */
        fun matchCase(w: String, like: String): String = when {
            like.length > 1 && like.all { !it.isLetter() || it.isUpperCase() } -> w.uppercase()
            like.firstOrNull()?.isUpperCase() == true -> w.replaceFirstChar { it.uppercaseChar() }
            else -> w
        }

        /**
         * Palabras frecuentes del español, de más a menos usadas (escritas a mano). Si una palabra existe con y
         * sin tilde (esta/está, que/qué, paso/pasó…) están las dos, para no "corregir" ninguna.
         */
        private const val BASE = """
de la que el en y a los se del las un por con no una su para es al lo como más mas pero sus le ya o este sí si
porque esta está entre cuando muy sin sobre también me hasta hay donde dónde quien quién desde todo nos durante
todos uno les ni contra otros ese eso ante ellos e esto mí mi antes algunos qué unos yo otro otras otra él tanto esa
estos mucho quienes nada muchos cual cuál poco ella estar estas algunas algo nosotros mis tú tu te ti tus ellas
nosotras vosotros vosotras os mío mía tuyo tuya suyo suya nuestro nuestra vuestro vuestra cómo cuándo cuánto
cuánta cuántos solo sólo aún aun ya bien mal así aquí allí ahí hoy ayer mañana ahora luego después antes
pronto tarde temprano siempre nunca jamás tampoco todavía entonces pues además casi quizá quizás también
hola gracias vale ok okey bueno buena buenos buenas adiós hasta luego perdón perdona perdone lo siento claro
genial perfecto estupendo guay vale venga vamos oye mira dime digo dices dice decir sé sabes sabe saber creo crees
cree creer pienso piensas piensa pensar parece parecer pasa pasar paso pasó pasado gusta gustan encanta encantan
quiero quieres quiere querer puedo puedes puede poder tengo tienes tiene tener voy vas va ir vengo vienes viene venir
hago haces hace hacer hecho estoy estás estamos estáis están soy eres somos sois son era eras éramos eran fue fui
fuiste fuimos fueron he has ha hemos habéis han había habías habíamos habían haber sería seré será serán estaré
estará iba ibas íbamos iban hice hizo hicimos dijo dije dijiste vi vio visto ver veo ves vemos ven llego llegó llegas
llega llegar llegamos salgo sales sale salir salimos como comes come comer comemos cenar cena comida comer desayuno
desayunar beber bebo agua café té cerveza vino trabajar trabajo trabajas estudio estudiar estudias llamo llamas
llama llamar llamada llamadas mensaje mensajes escribir escribo escribes leer leo hablar hablo hablas hablamos
habló dormir duermo jugar juego juegas comprar compro compra compré pagar pago esperar espero esperas esperamos
quedamos quedar queda quedo avísame avisa avisar recoger recojo recoges dejar dejo dejas traer traigo llevar llevo
mandar mando mandas enviar casa trabajo oficina clase colegio universidad examen exámenes
día días semana semanas mes meses año años ano anos hora horas minuto minutos segundo momento rato noche noches
tarde tardes mañanas fin finde lunes martes miércoles jueves viernes sábado domingo enero febrero marzo abril mayo
junio julio agosto septiembre octubre noviembre diciembre primavera verano otoño invierno
mamá papá madre padre hermano hermana hermanos hijo hija hijos abuelo abuela abuelos tío tía primo prima familia
amigo amiga amigos amigas novio novia pareja marido mujer hombre chico chica niño niña niños gente persona personas
señor señora vecino vecina compañero compañera jefe jefa médico médica profesor profesora
coche tren metro autobús avión bici moto taxi calle ciudad pueblo país españa español española inglés francés
playa montaña campo parque viaje viajes vacaciones hotel aeropuerto estación camino dirección sitio lugar zona
dinero euros euro precio cuenta tarjeta banco tienda supermercado farmacia hospital centro médico cita
cumpleaños fiesta boda partido película películas serie series libro libros foto fotos vídeo vídeos música
canción canciones teléfono móvil ordenador portátil correo número contraseña internet wifi aplicación aplicaciones
tiempo frío calor lluvia sol nieve viento
amor cariño besos beso abrazo abrazos guapa guapo bonita bonito precioso preciosa feliz contento contenta triste
cansado cansada enfermo enferma mejor peor mayor menor grande pequeño pequeña nuevo nueva viejo vieja último
última próximo próxima primero primera segundo segunda tercero tercera mismo misma otro igual diferente
fácil difícil útil rápido rápida lento despacio importante posible imposible seguro segura verdad mentira
problema problemas pregunta respuesta idea plan cosa cosas parte vez veces forma manera razón corazón
información situación educación relación atención posición reunión televisión versión función opción acción
canción avión camión ratón jamón millón montón balón limón melón salón sillón botón
también después además aquí allí ahí así todavía país países árbol lápiz sofá menú bebé mamá papá
música número teléfono último público práctico rápido sábado miércoles médico página fácil difícil
sueño baño daño dueño diseño otoño niño niña señor señora mañana compañero compañera pequeño pequeña enseñar
jaja jajaja jajajaja porfa favor
"""
    }
}
