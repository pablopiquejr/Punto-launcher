package com.tinta.launcher

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONObject

/** Tipos de app con los que se agrupa y se busca. */
enum class Kind(val label: String) {
    GAMES("JUEGOS"), MUSIC("MUSICA Y AUDIO"), VIDEO("VIDEO"), PHOTO("FOTOS Y CAMARA"),
    SOCIAL("SOCIAL Y MENSAJES"), NEWS("NOTICIAS Y LECTURA"), MAPS("MAPAS Y VIAJES"),
    PRODUCTIVITY("PRODUCTIVIDAD"), SHOPPING("COMPRAS"), FINANCE("BANCOS Y DINERO"), HEALTH("SALUD Y DEPORTE"),
    TOOLS("HERRAMIENTAS"), SYSTEM("SISTEMA"), OTHER("OTRAS");
}

/**
 * Un concepto agrupa palabras que puede escribir el usuario (español e inglés)
 * y las pistas para reconocer las apps que encajan: su tipo, palabras en el nombre o en el paquete.
 */
private class Concept(
    val words: List<String>,
    val kinds: Set<Kind> = emptySet(),
    val labelHints: List<String> = emptyList(),
    val pkgHints: List<String> = emptyList(),
    /** Si es true, cualquier app de ese tipo encaja (p. ej. "música" → todas las apps de audio). */
    val byKind: Boolean = true,
)

object AppIndex {

    /** Solo para pruebas: tipo forzado por paquete. */
    @JvmStatic var kindForTests: Map<String, Kind> = emptyMap()

    private val concepts = listOf(
        Concept(listOf("MUSICA", "MUSIC", "CANCION", "CANCIONES", "SONG", "SONGS", "AUDIO", "ESCUCHAR", "LISTEN", "PLAYLIST", "ALBUM", "DISCO"),
            setOf(Kind.MUSIC), listOf("MUSIC", "MUSICA", "SPOTIFY", "DEEZER", "TIDAL", "SOUNDCLOUD", "SHAZAM", "AMAZON MUSIC", "APPLE MUSIC"),
            listOf("music", "spotify", "deezer", "tidal", "soundcloud", "shazam", "audio", "player")),
        Concept(listOf("PODCAST", "PODCASTS", "RADIO", "AUDIOLIBRO", "AUDIOBOOK"),
            setOf(Kind.MUSIC), listOf("PODCAST", "RADIO", "IVOOX", "AUDIBLE", "STORYTEL", "SPOTIFY", "POCKET CASTS", "CASTBOX", "PODIMO"),
            listOf("podcast", "radio", "ivoox", "audible", "storytel", "pocketcasts", "castbox", "podimo"), byKind = false),
        Concept(listOf("VIDEO", "VIDEOS", "PELICULA", "PELICULAS", "PELIS", "MOVIE", "MOVIES", "SERIES", "SERIE", "TV", "TELE", "STREAMING", "VER"),
            setOf(Kind.VIDEO), listOf("YOUTUBE", "NETFLIX", "PRIME VIDEO", "DISNEY", "HBO", "MAX", "TWITCH", "MOVISTAR", "RTVE", "ATRESPLAYER", "FILMIN", "VLC", "TV"),
            listOf("video", "youtube", "netflix", "disney", "hbo", "twitch", "tv", "vlc", "player")),
        Concept(listOf("FOTO", "FOTOS", "PHOTO", "PHOTOS", "IMAGEN", "IMAGENES", "GALERIA", "GALLERY", "CAMARA", "CAMERA", "SELFIE", "EDITAR"),
            setOf(Kind.PHOTO), listOf("FOTO", "PHOTO", "GALER", "GALLERY", "CAMARA", "CAMERA", "SNAPSEED", "LIGHTROOM", "VSCO", "PICSART"),
            listOf("photo", "gallery", "camera", "snapseed", "lightroom", "vsco", "picsart")),
        Concept(listOf("CHAT", "MENSAJE", "MENSAJES", "MESSAGE", "MESSAGES", "SMS", "HABLAR", "TALK", "WASAP"),
            setOf(Kind.SOCIAL), listOf("WHATSAPP", "TELEGRAM", "SIGNAL", "MESSENGER", "MENSAJES", "MESSAGES", "DISCORD", "SLACK", "LINE", "WECHAT"),
            listOf("whatsapp", "telegram", "signal", "messag", "mms", "discord", "slack")),
        Concept(listOf("SOCIAL", "REDES", "RED", "AMIGOS", "FRIENDS"),
            setOf(Kind.SOCIAL), listOf("INSTAGRAM", "FACEBOOK", "TIKTOK", "TWITTER", "THREADS", "SNAPCHAT", "BEREAL", "PINTEREST", "REDDIT", "LINKEDIN", "BLUESKY", "MASTODON", "X"),
            listOf("instagram", "facebook", "tiktok", "musically", "twitter", "threads", "snapchat", "pinterest", "reddit", "linkedin", "bsky", "mastodon")),
        Concept(listOf("LLAMAR", "LLAMADA", "LLAMADAS", "CALL", "CALLS", "TELEFONO", "PHONE", "MARCAR", "DIAL", "CONTACTOS", "CONTACTS"),
            emptySet(), listOf("TELEFONO", "PHONE", "CONTACT", "CONTACTO", "DIALER", "MARCADOR"),
            listOf("dialer", "phone", "contacts", "telecom")),
        Concept(listOf("CORREO", "EMAIL", "MAIL", "E-MAIL", "EMAILS"),
            setOf(Kind.PRODUCTIVITY), listOf("GMAIL", "MAIL", "CORREO", "OUTLOOK", "PROTON", "SPARK", "YAHOO"),
            listOf("gm", "mail", "outlook", "proton", "email"), byKind = false),
        Concept(listOf("MAPA", "MAPAS", "MAP", "MAPS", "GPS", "NAVEGAR", "NAVIGATION", "RUTA", "DIRECCION", "LLEGAR"),
            setOf(Kind.MAPS), listOf("MAPS", "MAPAS", "WAZE", "GOOGLE MAPS", "CITYMAPPER", "MAPS.ME", "OSMAND", "HERE"),
            listOf("maps", "waze", "citymapper", "osmand", "navigation")),
        Concept(listOf("VIAJE", "VIAJES", "TRAVEL", "VUELO", "VUELOS", "FLIGHT", "HOTEL", "TREN", "TRAIN", "TAXI", "COCHE", "BUS", "TRANSPORTE", "METRO"),
            setOf(Kind.MAPS), listOf("UBER", "CABIFY", "BOLT", "FREENOW", "BLABLACAR", "RENFE", "IRYO", "OUIGO", "RYANAIR", "VUELING", "IBERIA", "BOOKING", "AIRBNB", "SKYSCANNER", "TRIP", "EMT", "METRO"),
            listOf("uber", "cabify", "bolt", "mytaxi", "freenow", "blablacar", "renfe", "ryanair", "vueling", "iberia", "booking", "airbnb", "skyscanner", "trip"), byKind = false),
        Concept(listOf("COMIDA", "FOOD", "COMER", "PEDIR", "DELIVERY", "RESTAURANTE", "RESTAURANT", "PIZZA", "CENA"),
            emptySet(), listOf("GLOVO", "JUST EAT", "UBER EATS", "DELIVEROO", "TOO GOOD", "TELEPIZZA", "DOMINO", "BURGER", "MCDONALD", "THEFORK", "TENEDOR"),
            listOf("glovo", "justeat", "ubereats", "deliveroo", "toogoodtogo", "telepizza", "dominos", "burgerking", "mcdonalds", "thefork")),
        Concept(listOf("COMPRAR", "COMPRAS", "SHOP", "SHOPPING", "TIENDA", "STORE", "ROPA", "PEDIDO", "PEDIDOS", "OFERTAS"),
            setOf(Kind.SHOPPING), listOf("AMAZON", "ALIEXPRESS", "SHEIN", "TEMU", "ZARA", "WALLAPOP", "VINTED", "EBAY", "CARREFOUR", "MERCADONA", "LIDL", "DECATHLON", "IKEA", "PLAY STORE", "MIRAVIA"),
            listOf("amazon", "aliexpress", "shein", "temu", "zara", "wallapop", "vinted", "ebay", "carrefour", "lidl", "decathlon", "ikea", "vending")),
        Concept(listOf("BANCO", "BANK", "DINERO", "MONEY", "PAGAR", "PAY", "PAGO", "PAGOS", "CUENTA", "TARJETA", "BIZUM", "TRANSFERENCIA", "INVERTIR", "CRYPTO"),
            setOf(Kind.FINANCE), listOf("BANCO", "BANK", "BBVA", "SANTANDER", "CAIXA", "SABADELL", "ING", "REVOLUT", "N26", "PAYPAL", "WALLET", "BIZUM", "OPENBANK", "UNICAJA", "KUTXA", "BANKINTER", "TRADE", "BINANCE", "COINBASE"),
            listOf("bank", "banco", "bbva", "santander", "caixa", "sabadell", "ing", "revolut", "n26", "paypal", "wallet", "bizum", "openbank", "bankinter", "binance", "coinbase", "trade")),
        Concept(listOf("JUEGO", "JUEGOS", "GAME", "GAMES", "JUGAR", "PLAY", "GAMING"),
            setOf(Kind.GAMES), listOf("GAME", "JUEGO"), listOf("game", "games", "supercell", "king.", "rovio", "mojang", "gameloft", "miniclip", "zynga", "playrix")),
        Concept(listOf("NOTICIAS", "NEWS", "PERIODICO", "DIARIO", "PRENSA", "LEER", "READ", "LIBRO", "LIBROS", "BOOK", "BOOKS", "EBOOK", "KINDLE", "REVISTA"),
            setOf(Kind.NEWS), listOf("NEWS", "NOTICIAS", "PAIS", "MUNDO", "MARCA", "AS", "ABC", "KINDLE", "LIBROS", "BOOKS", "POCKET", "FEEDLY", "KOBO", "MEDIUM"),
            listOf("news", "noticias", "elpais", "elmundo", "marca", "kindle", "books", "pocket", "feedly", "kobo", "medium", "reader")),
        Concept(listOf("TIEMPO", "WEATHER", "CLIMA", "LLUVIA", "RAIN", "TEMPERATURA", "PREVISION"),
            emptySet(), listOf("TIEMPO", "WEATHER", "CLIMA", "AEMET", "METEO", "ELTIEMPO"),
            listOf("weather", "tiempo", "aemet", "meteo", "clima")),
        Concept(listOf("NOTA", "NOTAS", "NOTE", "NOTES", "APUNTES", "TAREAS", "TAREA", "TODO", "TASKS", "LISTA", "RECORDATORIO", "RECORDATORIOS", "REMINDER", "DOCUMENTOS", "DOCS", "OFICINA", "OFFICE", "TRABAJO", "WORK"),
            setOf(Kind.PRODUCTIVITY), listOf("NOTAS", "NOTES", "KEEP", "NOTION", "OBSIDIAN", "EVERNOTE", "TODOIST", "TICKTICK", "TAREAS", "TASKS", "DOCS", "WORD", "EXCEL", "SHEETS", "DRIVE", "OFFICE", "TEAMS", "ZOOM", "MEET", "SLACK"),
            listOf("notes", "keep", "notion", "obsidian", "evernote", "todoist", "ticktick", "tasks", "docs", "office", "word", "excel", "sheets", "drive", "teams", "zoom", "meet"), byKind = false),
        Concept(listOf("CALENDARIO", "CALENDAR", "AGENDA", "CITA", "CITAS", "EVENTO", "EVENTOS", "AGENDAR"),
            setOf(Kind.PRODUCTIVITY), listOf("CALENDAR", "CALENDARIO", "AGENDA"), listOf("calendar"), byKind = false),
        Concept(listOf("ALARMA", "ALARMAS", "ALARM", "RELOJ", "CLOCK", "DESPERTADOR", "TEMPORIZADOR", "TIMER", "CRONOMETRO", "HORA"),
            emptySet(), listOf("RELOJ", "CLOCK", "ALARM"), listOf("clock", "alarm")),
        Concept(listOf("SALUD", "HEALTH", "DEPORTE", "SPORT", "SPORTS", "CORRER", "RUN", "RUNNING", "GYM", "GIMNASIO", "FITNESS", "PASOS", "STEPS", "DORMIR", "SLEEP", "MEDICO", "MEDITAR"),
            setOf(Kind.HEALTH), listOf("FIT", "HEALTH", "SALUD", "STRAVA", "GARMIN", "ZEPP", "SAMSUNG HEALTH", "NIKE", "ADIDAS", "MYFITNESSPAL", "HEADSPACE", "CALM", "SLEEP"),
            listOf("fit", "health", "strava", "garmin", "zepp", "huami", "nike", "adidas", "runtastic", "myfitnesspal", "headspace", "calm", "sleep")),
        Concept(listOf("NAVEGADOR", "BROWSER", "INTERNET", "WEB", "BUSCAR", "SEARCH", "GOOGLE"),
            emptySet(), listOf("CHROME", "FIREFOX", "BRAVE", "OPERA", "EDGE", "DUCKDUCKGO", "SAMSUNG INTERNET", "VIVALDI", "GOOGLE"),
            listOf("chrome", "firefox", "brave", "opera", "edge", "duckduckgo", "browser", "vivaldi", "googlequicksearchbox")),
        Concept(listOf("AJUSTES", "SETTINGS", "CONFIGURACION", "CONFIG", "OPCIONES", "WIFI", "BLUETOOTH", "BATERIA", "BATTERY"),
            setOf(Kind.SYSTEM), listOf("AJUSTES", "SETTINGS", "CONFIGURACION"), listOf("settings"), byKind = false),
        Concept(listOf("ARCHIVOS", "FILES", "DESCARGAS", "DOWNLOADS", "CARPETA", "DOCUMENTO", "PDF"),
            setOf(Kind.TOOLS), listOf("ARCHIVOS", "FILES", "DESCARGAS", "DOWNLOADS", "PDF", "ADOBE"),
            listOf("files", "documentsui", "filemanager", "pdf", "adobe"), byKind = false),
        Concept(listOf("CALCULADORA", "CALCULATOR", "CALCULAR", "SUMAR", "CUENTAS"),
            setOf(Kind.TOOLS), listOf("CALCULADORA", "CALCULATOR"), listOf("calculator", "calc"), byKind = false),
        Concept(listOf("TRADUCIR", "TRADUCTOR", "TRANSLATE", "TRANSLATOR", "IDIOMA", "IDIOMAS", "INGLES", "LANGUAGE"),
            setOf(Kind.TOOLS), listOf("TRADUCTOR", "TRANSLATE", "DEEPL", "DUOLINGO", "BABBEL"), listOf("translate", "deepl", "duolingo", "babbel"), byKind = false),
        Concept(listOf("IA", "AI", "ASISTENTE", "ASSISTANT", "CHATBOT", "PREGUNTAR"),
            emptySet(), listOf("CLAUDE", "CHATGPT", "GEMINI", "COPILOT", "PERPLEXITY", "ASSISTANT", "ASISTENTE"),
            listOf("anthropic", "openai", "gemini", "copilot", "perplexity", "assistant")),
        Concept(listOf("GRABAR", "GRABADORA", "RECORDER", "VOZ", "VOICE", "MICROFONO"),
            setOf(Kind.TOOLS), listOf("GRABADORA", "RECORDER", "VOZ", "VOICE"), listOf("recorder", "soundrecorder", "voice"), byKind = false),
        Concept(listOf("LINTERNA", "FLASHLIGHT", "TORCH", "LUZ"), setOf(Kind.TOOLS), listOf("LINTERNA", "FLASHLIGHT", "TORCH"), listOf("flashlight", "torch"), byKind = false),
        Concept(listOf("SEGURIDAD", "SECURITY", "CONTRASENA", "CONTRASENAS", "PASSWORD", "PASSWORDS", "CLAVES", "VPN", "2FA", "AUTENTICADOR"),
            setOf(Kind.TOOLS), listOf("PASSWORD", "BITWARDEN", "1PASSWORD", "LASTPASS", "AUTHENTICATOR", "AUTENTICADOR", "VPN", "PROTON"),
            listOf("bitwarden", "1password", "lastpass", "authenticator", "vpn", "keepass"), byKind = false),
        Concept(listOf("TIENDA DE APPS", "APPS", "INSTALAR", "DESCARGAR APPS", "PLAYSTORE", "STORE"),
            setOf(Kind.SYSTEM), listOf("PLAY STORE", "GALAXY STORE", "APP STORE", "F-DROID"), listOf("vending", "fdroid", "galaxyapps"), byKind = false),
    )

    /** Abreviaturas habituales → palabra del nombre de la app. */
    private val aliases = mapOf(
        "YT" to listOf("YOUTUBE"), "IG" to listOf("INSTAGRAM"), "INSTA" to listOf("INSTAGRAM"), "WA" to listOf("WHATSAPP"),
        "WSP" to listOf("WHATSAPP"), "WASAP" to listOf("WHATSAPP"), "WHATS" to listOf("WHATSAPP"), "FB" to listOf("FACEBOOK"),
        "TG" to listOf("TELEGRAM"), "TT" to listOf("TIKTOK"), "GPT" to listOf("CHATGPT"), "MAIL" to listOf("GMAIL", "CORREO", "OUTLOOK"),
        "TW" to listOf("TWITTER", "X", "TWITCH"), "CAM" to listOf("CAMARA", "CAMERA"),
        "CALC" to listOf("CALCULADORA", "CALCULATOR"), "PS" to listOf("PLAY STORE"),
    )

    // ---------- Tipo de cada app ----------
    private val kindCache = HashMap<String, Kind>()

    fun kindOf(ctx: Context, app: App): Kind {
        val pkg = app.component.packageName
        kindForTests[pkg]?.let { return it }
        kindCache[pkg]?.let { return it }
        val k = fromSystem(ctx, pkg) ?: inferred(app) ?: Kind.OTHER
        kindCache[pkg] = k
        return k
    }

    private fun fromSystem(ctx: Context, pkg: String): Kind? = try {
        val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
        @Suppress("DEPRECATION")
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) Kind.GAMES
        else when (ai.category) {
            ApplicationInfo.CATEGORY_GAME -> Kind.GAMES
            ApplicationInfo.CATEGORY_AUDIO -> Kind.MUSIC
            ApplicationInfo.CATEGORY_VIDEO -> Kind.VIDEO
            ApplicationInfo.CATEGORY_IMAGE -> Kind.PHOTO
            ApplicationInfo.CATEGORY_SOCIAL -> Kind.SOCIAL
            ApplicationInfo.CATEGORY_NEWS -> Kind.NEWS
            ApplicationInfo.CATEGORY_MAPS -> Kind.MAPS
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> Kind.PRODUCTIVITY
            else -> if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 && inferred(null, pkg) == null) Kind.SYSTEM else null
        }
    } catch (_: Exception) { null }

    /** Si la app no declara tipo, se deduce por su nombre o paquete. */
    private fun inferred(app: App?, pkgOnly: String? = null): Kind? {
        val label = app?.let { DotFont.normalize(it.label) } ?: ""
        val pkg = (app?.component?.packageName ?: pkgOnly ?: "").lowercase()
        for (c in concepts) {
            if (c.kinds.isEmpty()) continue
            if (appMatches(c, label, pkg)) return c.kinds.first()
        }
        return null
    }

    private fun appMatches(c: Concept, label: String, pkg: String): Boolean =
        c.labelHints.any { h -> label == h || label.split(' ', '-', '.').contains(h) || (h.length >= 5 && label.contains(h)) } ||
            c.pkgHints.any { h -> pkg.split('.').any { part -> part == h || (h.length >= 5 && part.contains(h)) } }

    // ---------- Uso (para "recientes") ----------
    fun recordLaunch(ctx: Context, key: String) {
        val p = ctx.getSharedPreferences("tinta_usage", Context.MODE_PRIVATE)
        val o = JSONObject(p.getString("u", "{}")!!)
        val prev = o.optJSONArray(key)
        val count = (prev?.optInt(1) ?: 0) + 1
        o.put(key, org.json.JSONArray().put(System.currentTimeMillis()).put(count))
        p.edit().putString("u", o.toString()).apply()
    }

    /** clave → (último uso, número de usos) */
    fun usage(ctx: Context): Map<String, Pair<Long, Int>> {
        val o = JSONObject(ctx.getSharedPreferences("tinta_usage", Context.MODE_PRIVATE).getString("u", "{}")!!)
        return o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { it.getLong(0) to it.getInt(1) } }
    }

    // ---------- Búsqueda ----------
    private fun fold(s: String) = DotFont.normalize(s).replace('Ñ', 'N')

    private fun words(l: String) = l.split(' ', '-', '.', '_', ':', '&', '+').filter { it.isNotEmpty() }

    /** Distancia de edición (Levenshtein) con corte temprano. */
    private fun dist(a: String, b: String, max: Int): Int {
        if (abs(a.length - b.length) > max) return max + 1
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            var best = cur[0]
            for (j in 1..b.length) {
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                // letras cambiadas de sitio ("muisc") cuentan como un solo error
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prev2[j - 2] + 1)
                cur[j] = v
                best = minOf(best, v)
            }
            if (best > max) return max + 1
            prev2 = prev; prev = cur
        }
        return prev[b.length]
    }

    private fun abs(x: Int) = if (x < 0) -x else x

    /** ¿Lo escrito se parece a esta palabra (aunque tenga una errata o esté a medias)? */
    private fun near(q: String, w: String): Boolean {
        if (q.length < 3) return false
        val tol = if (q.length >= 7) 2 else 1
        if (w.startsWith(q)) return true
        // comparar con el principio de la palabra del mismo largo (permite escribir a medias con errata)
        val head = w.take(q.length)
        return dist(q, head, tol) <= tol || dist(q, w, tol) <= tol
    }

    /**
     * Puntuación de una app para lo escrito (menor = mejor; null = no encaja).
     * 0 empieza igual · 1 empieza una palabra · 2 contiene · 3 iniciales · 4 parecido (erratas) · 5 por concepto/tipo
     */
    fun score(ctx: Context, app: App, query: String): Int? {
        val q = fold(query.trim())
        if (q.isEmpty()) return null
        // tus etiquetas y el nombre original (si la renombraste) cuentan como si fueran el nombre
        val own = scoreName(ctx, app, q)
        val extra = (app.tags + (if (app.orig != app.label) listOf(app.orig) else emptyList())).mapNotNull { t ->
            val l = fold(t); val ws = words(l)
            when {
                l.startsWith(q) || ws.any { it.startsWith(q) } -> 1
                q.length >= 2 && l.contains(q) -> 2
                q.length >= 4 && words(q).all { qw -> ws.any { near(qw, it) } } -> 4
                else -> null
            }
        }.minOrNull()
        return listOfNotNull(own, extra).minOrNull()
    }

    private fun scoreName(ctx: Context, app: App, q: String): Int? {
        val l = fold(app.label)
        val ws = words(l)
        when {
            l.startsWith(q) -> return 0
            ws.any { it.startsWith(q) } -> return 1
            q.length >= 2 && l.contains(q) -> return 2
            ws.joinToString("") { it.take(1) }.startsWith(q) && q.length >= 2 -> return 3
        }
        aliases[q]?.let { al -> if (al.any { a -> l == a || ws.contains(a) || l.startsWith(a) }) return 1 }
        val qs = words(q)
        if (qs.all { qw -> ws.any { near(qw, it) } }) return 4
        // Por concepto: lo escrito activa un concepto (exacto o empezado; si no, con una errata) y la app encaja en él
        val pkg = app.component.packageName.lowercase()
        val kind = kindOf(ctx, app)
        for (c in conceptsFor(q)) {
            if ((c.byKind && kind in c.kinds) || appMatches(c, l, pkg)) return 5
        }
        // Por nombre del tipo ("juegos", "fotos"...)
        if (q.length >= 3 && words(fold(kind.label)).any { it.startsWith(q) }) return 5
        return null
    }

    private val conceptCache = HashMap<String, List<Concept>>()

    /** Conceptos que activa lo escrito: primero coincidencias exactas o empezadas; si no hay, con errata. */
    private fun conceptsFor(q: String): List<Concept> = conceptCache.getOrPut(q) {
        val qs = words(q)
        val direct = concepts.filter { c -> qs.any { qw -> c.words.any { cw -> cw == qw || (qw.length >= 3 && cw.startsWith(qw)) } } }
        direct.ifEmpty { concepts.filter { c -> qs.any { qw -> qw.length >= 5 && c.words.any { cw -> cw.length >= 5 && near(qw, cw) } } } }
    }

    enum class Sort(val label: String) { AZ("A-Z"), RECENT("RECIENTES"), KIND("TIPO") }

    /** Ordena una lista de apps según el modo elegido. */
    fun sort(ctx: Context, list: List<App>, mode: Sort): List<App> = when (mode) {
        Sort.AZ -> list
        Sort.RECENT -> {
            val u = usage(ctx)
            list.sortedWith(compareByDescending<App> { u[it.key]?.first ?: 0L }.thenByDescending { u[it.key]?.second ?: 0 })
        }
        Sort.KIND -> list.sortedBy { kindOf(ctx, it).ordinal } // estable: dentro de cada tipo, A-Z
    }
}
