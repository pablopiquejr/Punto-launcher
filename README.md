# Punto — launcher minimalista de matriz de puntos

**Descargar:** [punto.apk](https://github.com/pablopiquejr/Punto-launcher/raw/main/descargar/punto.apk) — ábrela en el móvil para instalar (Android 8 o superior).

Launcher para Android 8 o superior (unos 65 KB, sin dependencias). Todo el texto se dibuja con una tipografía
propia de puntos 5×7: hora, fecha, batería y nombres de las apps. Solo negro, blanco, grises y rojo.

En la pantalla principal solo hay **las apps que tú fijes (de 1 a 12)**, únicamente con su nombre. Todas las demás se abren **escribiendo**.

## Uso
| Acción | Resultado |
|---|---|
| Tocar la línea `>` o una zona vacía | Abre el **buscador**: lista de todas las apps con orden **A-Z · RECIENTES · TIPO**; **Intro** abre el mejor resultado (en rojo) |
| Deslizar ← / → | Abre la app asignada a cada lado |
| Tocar la hora | App del reloj |
| Mantener pulsada la hora, o tocar `···` abajo a la derecha | **Ajustes** |
| Mantener pulsada una app | Fijar/quitar, subir/bajar, asignar a deslizar ← o →, info, desinstalar |
| Escribir `salir` | **Salida de emergencia**: abrir otro launcher, cambiar el predeterminado o ir a Ajustes del móvil |
| Deslizar ↓ | Cierra el teclado o abre las notificaciones |

## Ajustes
- **Launcher predeterminado**: abre el diálogo del sistema para usar Punto como pantalla de inicio.
- **Fondo**: 228 fondos de puntos en negro, blanco y grises, con variantes en rojo (12 tonos × 19 patrones), **animados** (opcional) y copiados también al fondo del sistema.
- **Apps en inicio**: de 1 a 12. **Lado**: izquierda, centro o derecha.
- **Deslizar ← / →** y **Tocar la hora**: qué app abre cada gesto.
- **Salir del launcher** y **Ajustes del móvil**: por si quieres volver a tu launcher anterior.

## Novedades
Lo que trae cada versión está en [`descargar/version.txt`](descargar/version.txt), debajo del número de versión.

## Instalar
- **APK ya compilado:** pasa `Punto-launcher.apk` al móvil, ábrelo y permite instalar desde esa fuente.
- **Desde el código:** abre esta carpeta en Android Studio → Run ▶ (o `./gradlew assembleRelease`).

Luego pulsa Inicio y elige **Punto** como launcher predeterminado.


## Tiempo en el fondo (opcional)
Ajustes › Tiempo en el fondo. Pide ubicación aproximada y consulta el tiempo actual en Open-Meteo
(coordenadas redondeadas a ~1 km, cada 30 min como mucho). Muestra un icono de puntos animado
(sol, luna, nubes, lluvia, tormenta, nieve o niebla) con la temperatura. Al tocarlo abre la app del tiempo que elijas
o, en automático, la de tu móvil (Nothing, Pixel, Samsung, Xiaomi, OPPO, vivo, Huawei, Motorola…; si no hay,
la busca por su nombre y, en último caso, abre la previsión en el buscador). La hora hace lo mismo con el reloj.

## Teclado de puntos
Punto incluye un teclado propio con teclas de matriz de puntos y los colores del fondo elegido.
Actívalo en Ajustes de Punto › Teclado (o Ajustes del móvil › Sistema › Teclado › Teclados en pantalla).
- Mantener pulsada una vocal: vocal con tilde. Q, W, R, T, Y, P: números. N: Ñ.
- ⇧ una vez: mayúscula; dos veces seguidas: bloqueo de mayúsculas.
- Mantener ⌫: borrado continuo. Mantener el espacio: cambiar de teclado.

## Buscador avanzado
- **Deslizar hacia arriba** (desde el centro de la pantalla, no desde el borde de abajo) abre el buscador.
- **Una sola coincidencia:** si lo que escribes (2 letras o más) solo encaja con una app, se abre sola tras medio segundo; si sigues escribiendo, se cancela. Se puede quitar en Ajustes › Abrir si solo hay una.
- **Orden** (solo al abrir el buscador con el botón `>`): A-Z, recientes (según lo que abres desde Punto) o por tipo (juegos, música y audio, vídeo, fotos, social,
  noticias, mapas y viajes, productividad, compras, bancos, salud, herramientas, sistema).
- **No hace falta el nombre exacto:**
  - Erratas: `spotfy` → Spotify, `muisc` → apps de música.
  - Conceptos en español e inglés: `music`/`música` → YouTube Music, Spotify, Deezer, Shazam…; `juegos`, `banco`,
    `taxi`, `comida`, `series`, `correr`, `podcast`, `tiempo`, `ia`, `comprar`, `fotos`, `chat`…
  - Abreviaturas: `yt`, `ig`, `wsp`, `fb`, `tg`, `calc`…
- El tipo sale de la categoría que cada app declara a Android; si no la declara, se deduce por su nombre y paquete.
  Todo funciona sin conexión.

## Teclado en todo el móvil
Android no permite que una app cambie el teclado del sistema por su cuenta. Punto lo hace en dos toques:
Ajustes de Punto › Teclado en todo el móvil (o el aviso «USAR TECLADO DE PUNTOS» en inicio):
1. Te lleva a la lista de teclados: activa «Punto · teclado» y vuelve atrás.
2. Punto abre el selector de teclado: elige «Punto · teclado».

Desde entonces es el teclado de **todas** las apps y toma los colores del fondo que elijas en Punto.

**Cambio automático (opcional):** si conectas el móvil a un ordenador y ejecutas una vez
`adb shell pm grant com.tinta.launcher android.permission.WRITE_SECURE_SETTINGS`,
Punto podrá activarlo y ponerlo de teclado del sistema él solo, sin pasos.

## Bloqueo de apps (Ajustes › Bienestar › Bloqueo de apps)
- **Pausa cada 15 min** (configurable): tras 15 min seguidos en una app aparece una pantalla de puntos
  y hay que resolver **3 problemas** para seguir. Esperar no la quita: si vuelves a la app, vuelve el reto.
- **Límite diario** (de serie 60 min, sumando todas las apps): al pasarlo, las apps quedan bloqueadas
  hasta mañana. No hay atajo: solo se cambia en Ajustes de Punto resolviendo **5 problemas**.
- **Problemas generados al momento**, nunca de una lista. De serie, **ajedrez: mate en 2** (se puede cambiar a
  matemáticas o mixto):
  - Mate en 2 con una sola primera jugada ganadora, comprobada por un motor de ajedrez propio. Juegas tu jugada,
    el rival responde con su mejor defensa y das mate. Tablero de puntos en grises, piezas blancas y negras.
    Punto guarda unos cuantos tableros ya calculados para que salgan al instante, y cada uno se usa una sola vez.
  - Operaciones con 2 operadores y 3 números; las sumas y restas, con números de 3 cifras:
    `662 + 374 - 152`, `(245 + 175) × 3`, `48 ÷ 6 + 527`.
  - Si fallas, sale otro distinto. Botón **PISTA**: el primer paso de la cuenta o la pieza que hay que mover.
- **Apps libres**: todas cuentan salvo las que liberes (Maps, música…). Liberar una cuesta 3 problemas y es para siempre;
  volver a bloquearla es gratis. Punto, teléfono, ajustes y el teclado nunca se bloquean.
- Endurecer es gratis (activar, bajar el límite o la pausa); relajar cuesta: subirlos 3 problemas
  (5 si hoy ya te pasaste), apagar el bloqueo 5.
- Necesita **Acceso a datos de uso** y **Mostrar encima de otras apps** (filas en la propia pantalla).
  Usa un servicio con una notificación mínima («Hoy X de 60 min»).
- Límites honestos: quien desinstale Punto o le quite los permisos en Ajustes del sistema se salta el bloqueo.

## Crear fondos
*Ajustes › Crear fondo* (o *Fondo › Crear fondo nuevo*): eliges uno o dos temas (música, espacio, mar, montaña,
ciudad, naturaleza, geométrico, amor, informática, videojuegos y animales: gato, perro, ciervo, pájaros, peces,
búho y ballena) y unos colores, y Punto dibuja una figura
original de puntos; cada «Otra versión» sale distinta. Al mezclar dos temas cada uno va en su sitio: el paisaje
abajo y la figura encima, dos paisajes escalonados o dos figuras una sobre otra, sin solaparse. También pasa una foto tuya a puntos (recortada a la pantalla; se puede invertir).
Videojuegos va sobre todo en estética arcade: bloques que caen y completan líneas, rompeladrillos con bola y
pala, o laberinto con un comecocos que se come los puntos (personajes propios, no los de ningún juego).
Todos se animan si el fondo animado está activado.

## Accesos de inicio
- **Mantén pulsado un acceso y arrástralo**: la fila va con el dedo, las demás se apartan y se queda donde la sueltes. Si la sueltas sin moverla, sale su menú.
- Si queda hueco, aparece un **+** rojo: tócalo, busca la app y se fija en inicio.
- **Mantén pulsado el fondo** para abrir los ajustes. En *Ajustes › Botón de ajustes en inicio* puedes quitar los tres puntos.

## Juguetes de puntos
- Círculo de 25×25 puntos en inicio, al otro lado de las apps (como la pantallita de puntos de los Nothing).
- **Toca** para jugar; **mantén pulsado** para elegir otro juguete o quitarlo. También en *Ajustes › Juguetes de puntos*.
- Cara o cruz, dado, bola mágica, piedra papel tijera, caritas, botella, reloj, batería, cronómetro, nivel de burbuja
  y **mascota**: shiba inu, gato, conejo, pollito, panda o pingüino, con emociones:
  - Te **saluda** contenta al desbloquear el móvil (salta, mueve las orejas y le sale un corazón).
  - Al **tocarla** reacciona al azar: feliz, enamorada, se ríe, se sorprende o te guiña. Si la tocas muchas veces
    seguidas se marea.
  - Sola: parpadea y respira; a la hora de comer tiene hambre, si no le haces caso se aburre y de noche se duerme.
  - **Hace su sonido** (guau, miau, pío…), sintetizado por la app; solo con el móvil en modo sonido.
    *Ajustes › Sonido de la mascota*: nunca, al tocarla, o también al saludarte.
- Solo blanco y negro (niveles de gris), como la matriz de los Nothing.

## Juego de la vida (fondo especial)
- *Ajustes › Juego de la vida*, *Fondo › Juego de la vida* o *Crear fondo › Especial*.
- Tocas o arrastras sobre los puntos para elegir las casillas vivas (las mismas que el fondo de inicio), o pones
  figuras clásicas (planeador, nave, púlsar, bellota…) o un reparto al azar. PROBAR lo simula ahí mismo.
- Al usarlo, el fondo simula el juego de la vida de Conway en tiempo real (una generación cada 0,35 s). Los bordes
  se tocan; si todo muere o se queda quieto, vuelve a empezar desde tu dibujo.

## Tamaño de letra
- *Ajustes › Tamaño de letra*: pequeña, normal, grande o enorme (inicio y ajustes). En normal los puntos encajan justo con los del fondo.

## Nombres y etiquetas
Mantén pulsada una app (o *Ajustes › Buscador › Nombres y etiquetas*) para **renombrarla** o ponerle
**etiquetas** (p. ej. «banco, dinero, nómina»). Al buscar cuentan el nombre nuevo, el original y las etiquetas.

## Cuadrícula

Toda la pantalla de inicio comparte una cuadrícula madre de 12 dp. Los puntos de cada
elemento (texto, icono del tiempo, botón de buscar) caen siempre sobre sus líneas, aunque
tengan otro tamaño. Los tamaños van por mitades (½, ¼, ⅛ del paso): un punto pequeño que
cae entre dos LEDs del fondo queda siempre justo en el centro.

### Notificación del bloqueo
Muestra la suma de todas las apps para el límite diario ("Todas: 45 min de 1 h · quedan 15 min") y lo que
llevas hoy en la app que estás usando. Tocarla abre los ajustes de Bienestar.

## Capturas
| Inicio | Buscador | Mate en 2 | Bloqueo |
|---|---|---|---|
| ![](capturas/01_inicio.png) | ![](capturas/02_buscador.png) | ![](capturas/07_mate_en_2.png) | ![](capturas/10_ajustes_bloqueo.png) |

Más en la carpeta `capturas/`.

## Compilar
```
./gradlew assembleRelease        # APK en app/build/outputs/apk/release/
./gradlew testDebugUnitTest      # pruebas y capturas (app/build/screens/)
```

## Actualizarse sola desde GitHub
La versión publicada vive en la rama `main`, carpeta `descargar/`:
- `descargar/punto.apk`: el APK firmado (es el enlace de descarga para compartir).
- `descargar/version.txt`: primera línea, número de versión (`versionCode`); segunda, nombre (p. ej. `7.11`).

Para publicar una versión nueva: sube `versionCode`/`versionName` en `app/build.gradle.kts`, compila con
`./gradlew assembleRelease`, copia el APK a `descargar/punto.apk`, actualiza `descargar/version.txt` y haz push.

En el móvil, al volver a inicio (como mucho cada hora), Punto mira `version.txt`. Si hay una versión nueva:
- sale **NUEVA VERSION x >** en rojo en la pantalla de inicio y una notificación; al tocar se descarga e instala;
- con **Ajustes › Actualizaciones › Actualizar solo** activado (y el permiso para instalar dado), se instala sin preguntar.

La primera vez Android pide dos cosas: permitir a Punto instalar apps y confirmar la instalación.
Desde Android 12, las siguientes se instalan sin preguntar (Punto pasa a ser quien instaló Punto).

**Clave de firma (importante):** todas las versiones deben firmarse con la misma clave o Android no deja actualizar.
La clave **no** se sube al repositorio; para compilar en local, copia `punto.jks` a `keystore/punto.jks`.
Opcional: con el secreto `PUNTO_KEYSTORE_B64` (el `punto.jks` en base64) puedes compilar también en GitHub
desde *Actions › Publicar APK › Run workflow*.
