# Podcast Voz — APK nativo para Joselo

Reproductor de podcasts que usa el **canal de voz** (como nota de voz de WhatsApp)
para saltarse el secuestro de audio multimedia de Android Auto hacia las bocinas del GAC.

## Cómo funciona
- `AudioAttributes.USAGE_VOICE_COMMUNICATION` + `CONTENT_TYPE_SPEECH`
- `AudioManager.MODE_IN_COMMUNICATION`, speakerphone off
- API 31+: `setCommunicationDevice()` al audífono Bluetooth/BLE/USB detectado
- Bluetooth SCO clásico: `startBluetoothSco()` + `setBluetoothScoOn(true)`
- Servicio en primer plano (mediaPlayback) + MediaSession + notificación Play/Pausa/Parar
- Botón **Modo VOZ/MEDIA** para comparar en el momento (MEDIA = normal, se va al coche)

Trade-off honesto: SCO es mono y de menor fidelidad/bajito que A2DP/Spotify.
Es el precio de que Android Auto no se lo lleve a las bocinas. Sin root.

## Podcasts (feeds verificados 22-dic-2026)
- LOS RESOLVEDORES — sin feed propio; episodios filtrados del feed de Se Me Subió el Muerto
  `https://anchor.fm/s/2c3d6c98/podcast/rss`
- SE ME SUBIÓ EL MUERTO — `https://anchor.fm/s/2c3d6c98/podcast/rss`
- HERMANOS DE LECHE — `https://www.spreaker.com/show/5337194/episodes/feed`
- LA COTORRISA — `https://feeds.simplecast.com/xE9e0As4`
- LOS CACHIRULES — `https://anchor.fm/s/d5ce612c/podcast/rss`

Botones gigantes, fondo negro AMOLED, -15s/+30s, velocidad 0.85–2x,
reanuda donde ibas por episodio.

## Instalar
1. Descarga `podcast-voz.apk` en el Pixel.
2. Ábrelo; Android pedirá permitir instalar apps de esa fuente (navegador/Archivos). Permite.
3. Acepta permisos de notificaciones y Bluetooth al abrir.
4. Conecta audífonos + CarlinKit, estacionado, elige podcast → episodio → escucha dónde sale.
   La app muestra arriba la ruta elegida, ej. `VOZ → <tu audífono>`.

## Recompilar
Opción A (la usada aquí, sin Gradle): JDK 17 + Android SDK build-tools 34 + platform 34,
script `build.sh` junto a este proyecto (javac → d8 → aapt2 → zipalign → apksigner).

Opción B (Android Studio): abre esta carpeta, espera sync (AGP 8.5.2, compileSdk 34,
minSdk 26, Java 17, sin dependencias), Build → Build APK(s).

## v3 (22-dic-2026) — interfaz premium
- AMOLED negro, portadas reales (iTunes, con caché en el teléfono), tarjeta
  destacada de Los Resolvedores + cuadrícula 2x2 con acento por podcast.
- Episodios: buscador, fecha, duración, "vas en X · %" con mini-barra de
  progreso guardado, episodio sonando resaltado.
- Reproductor grande: portada, barra de progreso arrastrable (seek),
  tiempo / restante, play circular gigante, -15s/+30s, velocidad, modo, parar.
- Ruta de audio en tarjeta propia; diagnóstico verde ahora colapsado.
- Ruteo de voz intacto (v2): funciona en Redmi Buds 6 Play con
  "Llamadas" activado en su Bluetooth. Misma firma: instala encima de v2.

## v4 (22-dic-2026) — Mix aleatorio + descartar escuchados
- 🔀 Mix aleatorio (tarjeta en inicio y botón en reproductor): carga los
  5 feeds, deduplica (Los Resolvedores gana el duplicado de Se Me Subió
  el Muerto), excluye escuchados y da un episodio al azar; al terminar
  uno, sigue solo con otro aleatorio. Botón "Siguiente del Mix" salta.
- ✓ Ya lo escuché: en el reproductor y en cada tarjeta de episodio,
  para descartar los que ya oyó antes de tener la app. Con deshacer (↩).
- Auto-descarte: al terminar un episodio se marca escuchado solo.
- Persistencia: SharedPreferences "listened" por URL del enclosure;
  sobrevive reinicios y actualizaciones (misma firma).
- Listas: "Ocultando escuchados" por defecto, botón 👁 para mostrarlos
  (atenuados, con ✓). Conteo "X episodios · Y sin escuchar" por podcast
  y total descartados en la tarjeta Mix.
- Ruteo de voz intacto (Redmi Buds 6 Play, "Llamadas" activado).

## v5 (22-dic-2026) — botón Mix gigante + audiolibros + Convoy gratis
- 🔀 Botón MIX GIGANTE arriba de todo, para tocar sin mirar manejando.
- 📚 Audiolibros gratis LibriVox (dominio público, español): Lazarillo
  de Tormes, Marianela, Leyendas de Bécquer, Pepita Jiménez.
- 🎙️ Convoy gratis: solo feeds públicos gratuitos que Convoy mismo
  publica (El Podcast de Olallo Rubio, La Punta del Iceberg). Sin
  contenido de paga.
- Sin pausa automática con pasajero: suena en un audífono también
  con pasajero, para no aburrirse/dormirse en Premier.
