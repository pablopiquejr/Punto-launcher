package com.tinta.launcher

import java.io.File
import java.text.Normalizer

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

    init {
        if (spanish) BASE.split(' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, w ->
            if (w !in rank) { rank[w] = i; byFold.getOrPut(fold(w)) { ArrayList() } += w }
        }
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
        fun add(w: String) {
            if (!fold(w).startsWith(p)) return
            val s = (words[w] ?: 0) * 4f + (after?.get(w) ?: 0) * 12f +
                (rank[w]?.let { 3f * (1f - it / (rank.size + 1f)) } ?: 0f) +
                (if (fold(w) == p) 2f else 0f) // la misma palabra con tilde va primero
            score[w] = maxOf(score[w] ?: 0f, s)
        }
        rank.keys.forEach(::add)
        words.keys.forEach(::add)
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
    fun autocorrect(word: String, spell: Spell?): String? {
        load()
        val w = word.lowercase()
        if (w.length < 2 || !isWord(w)) return null
        if (word.length > 1 && word.all { it.isUpperCase() }) return null // siglas
        if (known(w)) return null
        // tilde o eñe que faltan, cuando sin ellas no es otra palabra: cancion → canción, manana → mañana
        byFold[fold(w)]?.let { same -> if (same.size == 1 && same[0] != w) return same[0] }
        if (spell != null) {
            if (spell.inDictionary) return null
            // lo que proponga el corrector del sistema (el de Google) va primero: si lo marca como errata
            // o como sugerencia recomendada, se sustituye
            val s0 = spell.suggestions.firstOrNull()?.lowercase() ?: return null
            if (!(spell.typo || spell.recommended) || ' ' in s0) return null
            val max = when { w.length <= 3 -> 1; w.length <= 6 -> 2; else -> 3 }
            return if (distance(fold(w), fold(s0)) <= max) s0 else null
        }
        // sin corrector del sistema: solo errores de una letra en palabras largas
        if (w.length < 4) return null
        val fw = fold(w)
        return (rank.keys + words.filter { it.value >= 3 }.keys).asSequence()
            .filter { abs(it.length - w.length) <= 1 && distance(fw, fold(it)) == 1 }
            .maxByOrNull { (words[it] ?: 0) * 4f + (rank[it]?.let { r -> 3f * (1f - r / (rank.size + 1f)) } ?: 0f) }
    }

    companion object {
        @Volatile private var resetGen = 0

        /** Borra lo aprendido (archivo y lo que tenga en memoria el teclado). */
        fun forget(f: File) { resetGen++; f.delete() }

        private fun abs(x: Int) = if (x < 0) -x else x

        /** Sin tildes ni diéresis, ñ → n y en minúsculas: para comparar lo que tecleas con el diccionario. */
        fun fold(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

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
