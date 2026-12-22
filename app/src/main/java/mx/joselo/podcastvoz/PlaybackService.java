package mx.joselo.podcastvoz;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.*;
import android.util.Log;

import java.util.List;
import java.util.Locale;

/**
 * v2: en v1 el audio seguia en bocinas del GAC en VOZ y MEDIA.
 * Causas probables corregidas:
 *  1) Se elegia el PRIMER dispositivo SCO de la lista, que puede ser el
 *     manos libres del coche/CarlinKit, no los audifonos. Ahora se puntuan
 *     dispositivos, se excluyen nombres tipo coche y el usuario puede
 *     FORZAR un dispositivo tocandolo en pantalla.
 *  2) startBluetoothSco() es asincrono: se reproducia antes de que SCO
 *     conectara. Ahora se espera al estado SCO conectado (max ~4 s).
 *  3) MediaPlayer.setPreferredDevice() al audifono elegido.
 *  4) Re-asercion cada segundo: si Android Auto / el coche roba la ruta
 *     de comunicacion, se vuelve a fijar el audifono.
 *  5) Tercer modo VOZ+CALL (MODE_IN_CALL) por si IN_COMMUNICATION no basta.
 *  6) Debug en pantalla con todos los dispositivos y la ruta real.
 */
public class PlaybackService extends Service {
    public static final String ACTION_PLAY = "mx.joselo.podcastvoz.PLAY";
    public static final String ACTION_TOGGLE = "mx.joselo.podcastvoz.TOGGLE";
    public static final String ACTION_STOP = "mx.joselo.podcastvoz.STOP";
    public static final String ACTION_SEEK = "mx.joselo.podcastvoz.SEEK";
    public static final String ACTION_SPEED = "mx.joselo.podcastvoz.SPEED";
    public static final String ACTION_MODE = "mx.joselo.podcastvoz.MODE";
    public static final String ACTION_DEVICE = "mx.joselo.podcastvoz.DEVICE";
    public static final String ACTION_SEEK_TO = "mx.joselo.podcastvoz.SEEK_TO";
    public static final String BROADCAST = "mx.joselo.podcastvoz.STATE";

    public static volatile boolean running = false;
    public static volatile boolean playing = false;
    /** 0=VOZ (IN_COMMUNICATION) 1=VOZ+CALL (IN_CALL) 2=MEDIA */
    public static volatile int routeMode = 0;
    public static volatile boolean voiceMode = true;
    public static volatile String curTitle = "", curShow = "", curUrl = "", status = "", curCover = "";
    public static volatile String debug = "";
    public static volatile String preferredName = "";
    public static volatile int positionMs = 0, durationMs = 0;
    /** v4 Mix: MainActivity activa mixMode; al terminar un episodio el
     *  servicio lo marca escuchado y avisa via lastFinishedAt para que
     *  la Activity ponga el siguiente aleatorio. */
    public static volatile boolean mixMode = false;
    public static volatile String lastFinishedUrl = "";
    public static volatile long lastFinishedAt = 0;
    public static volatile float speed = 1.0f;

    private MediaPlayer player;
    private AudioManager audio;
    private MediaSession session;
    private Handler handler = new Handler(Looper.getMainLooper());
    private Runnable ticker;
    private AudioFocusRequest focusReq;
    private BroadcastReceiver scoReceiver;
    private volatile boolean scoConnected = false;
    private int pendingSeek = -1;
    private String pendingStartUrl = null;

    @Override public void onCreate() {
        super.onCreate();
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        session = new MediaSession(this, "PodcastVoz");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { toggle(true); }
            @Override public void onPause() { toggle(false); }
            @Override public void onStop() { stopAll(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
        });
        session.setActive(true);
        scoReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1);
                scoConnected = (st == AudioManager.SCO_AUDIO_STATE_CONNECTED);
                Log.i("PodcastVoz", "SCO state=" + st);
                refreshDebug();
                broadcast();
            }
        };
        registerReceiver(scoReceiver,
                new IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED));
        refreshDebug();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_STICKY;
        String a = intent.getAction();
        if (ACTION_PLAY.equals(a)) {
            curUrl = intent.getStringExtra("url");
            curTitle = intent.getStringExtra("title");
            curShow = intent.getStringExtra("show");
            curCover = intent.getStringExtra("cover");
            if (curCover == null) curCover = "";
            startForeground(1, buildNotification());
            playUrl(curUrl);
        } else if (ACTION_TOGGLE.equals(a)) {
            toggle(!playing);
        } else if (ACTION_STOP.equals(a)) {
            stopAll();
        } else if (ACTION_SEEK.equals(a)) {
            seekBy(intent.getIntExtra("delta", 0));
        } else if (ACTION_SEEK_TO.equals(a)) {
            seekTo(intent.getIntExtra("pos", 0));
        } else if (ACTION_SPEED.equals(a)) {
            cycleSpeed();
        } else if (ACTION_MODE.equals(a)) {
            routeMode = (routeMode + 1) % 3;
            voiceMode = routeMode != 2;
            if (curUrl != null && !curUrl.isEmpty() && player != null) {
                int pos = safePos();
                playUrl(curUrl);
                pendingSeek = pos;
            } else {
                applyRouting();
            }
            broadcast();
        } else if (ACTION_DEVICE.equals(a)) {
            preferredName = intent.getStringExtra("name");
            if (preferredName == null) preferredName = "";
            status = "Forzando: " + preferredName;
            if (curUrl != null && !curUrl.isEmpty() && player != null) {
                int pos = safePos();
                playUrl(curUrl);
                pendingSeek = pos;
            } else {
                applyRouting();
            }
            broadcast();
        }
        refreshDebug();
        return START_STICKY;
    }

    // ---------- seleccion de dispositivo ----------
    static boolean looksLikeCar(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        String[] bad = {"gac", "carlink", "carplay", "android auto", "auto kit",
                "autokit", "vehicle", "coche", "car ", " car", "aion", "smartbox",
                "dongle", "head unit", "headunit"};
        for (String b : bad) if (n.contains(b)) return true;
        return false;
    }

    static int score(AudioDeviceInfo d) {
        int t = d.getType();
        int s;
        switch (t) {
            case AudioDeviceInfo.TYPE_BLE_HEADSET: s = 100; break;
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: s = 90; break;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: s = 80; break;
            case AudioDeviceInfo.TYPE_USB_HEADSET: s = 70; break;
            case AudioDeviceInfo.TYPE_HEARING_AID: s = 60; break;
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: s = 30; break;
            default: return -1;
        }
        String n = String.valueOf(d.getProductName()).toLowerCase(Locale.ROOT);
        if (looksLikeCar(n)) s -= 200;
        String[] good = {"buds", "headset", "ear", "airpod", "pixel", "cmf",
                "audifono", "auricular", "headphone", "jbl", "sony", "bose"};
        for (String g : good) if (n.contains(g)) s += 20;
        return s;
    }

    AudioDeviceInfo pickDevice() {
        if (Build.VERSION.SDK_INT < 31) return null;
        List<AudioDeviceInfo> devs = audio.getAvailableCommunicationDevices();
        AudioDeviceInfo best = null;
        int bestScore = -1000;
        for (AudioDeviceInfo d : devs) {
            String name = String.valueOf(d.getProductName());
            if (!preferredName.isEmpty() && preferredName.equals(name)) return d;
            int s = score(d);
            if (s > bestScore) { bestScore = s; best = d; }
        }
        // si el mejor es claramente el coche y hay alternativa, ya quedo
        // penalizado; si SOLO hay coche, se devuelve igual y el debug lo dice
        return bestScore <= -100 ? null : best;
    }

    private AudioDeviceInfo applyRouting() {
        AudioDeviceInfo pick = null;
        try {
            if (voiceMode) {
                audio.setMode(routeMode == 1
                        ? AudioManager.MODE_IN_CALL
                        : AudioManager.MODE_IN_COMMUNICATION);
                audio.setSpeakerphoneOn(false);
                if (Build.VERSION.SDK_INT >= 31) {
                    pick = pickDevice();
                    if (pick != null) {
                        boolean ok = audio.setCommunicationDevice(pick);
                        status = (routeMode == 1 ? "VOZ+CALL" : "VOZ") + " → "
                                + pick.getProductName() + (ok ? "" : " (no acepto)");
                    } else {
                        status = "VOZ → sin audifono BT (solo coche?)";
                    }
                }
                if (audio.isBluetoothScoAvailableOffCall()) {
                    audio.startBluetoothSco();
                    audio.setBluetoothScoOn(true);
                }
            } else {
                releaseVoiceRouting();
                status = "MEDIA normal (puede irse al coche)";
            }
        } catch (Exception e) {
            Log.w("PodcastVoz", "routing", e);
            status = "Error ruta: " + e.getMessage();
        }
        refreshDebug();
        return pick;
    }

    private void releaseVoiceRouting() {
        try {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
            audio.setBluetoothScoOn(false);
            audio.stopBluetoothSco();
            scoConnected = false;
            audio.setMode(AudioManager.MODE_NORMAL);
        } catch (Exception ignored) {}
    }

    // ---------- reproduccion ----------
    private void playUrl(String url) {
        releasePlayer();
        AudioDeviceInfo pick = applyRouting();
        try {
            if (focusReq != null) audio.abandonAudioFocusRequest(focusReq);
            focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(buildAttrs())
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener(f -> {})
                    .build();
            int fr = audio.requestAudioFocus(focusReq);
            Log.i("PodcastVoz", "focus=" + fr);
        } catch (Exception ignored) {}

        player = new MediaPlayer();
        player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        player.setAudioAttributes(buildAttrs());
        if (pick != null && Build.VERSION.SDK_INT >= 28) {
            try { player.setPreferredDevice(pick); } catch (Exception ignored) {}
        }
        try {
            player.setDataSource(url);
        } catch (Exception e) {
            status = "Error URL: " + e.getMessage(); broadcast(); return;
        }
        status = "Cargando… " + status;
        running = true; playing = false;
        broadcast();
        player.setOnPreparedListener(mp -> {
            durationMs = mp.getDuration();
            int resume = pendingSeek >= 0 ? pendingSeek : savedPos(url);
            pendingSeek = -1;
            if (resume > 5000 && resume < durationMs - 10000) mp.seekTo(resume);
            applySpeed();
            pendingStartUrl = url;
            waitScoThenStart(mp, 0);
        });
        player.setOnCompletionListener(mp -> {
            playing = false; savePos(url, 0);
            Listened.mark(this, url); // auto-descartar al terminar
            lastFinishedUrl = url;
            lastFinishedAt = System.currentTimeMillis();
            status = mixMode ? "Terminado ✓ · siguiente del Mix…"
                    : "Terminado ✓ (descartado de tus listas)";
            refreshDebug(); broadcast(); updateNotification();
        });
        player.setOnErrorListener((mp, what, extra) -> {
            playing = false; status = "Error de reproduccion (" + what + "/" + extra + ")";
            refreshDebug(); broadcast(); return true;
        });
        player.prepareAsync();
    }

    /** Espera a que SCO conecte antes de arrancar (clave en v2). */
    private void waitScoThenStart(MediaPlayer mp, int attempt) {
        if (player != mp) return;
        boolean needSco = voiceMode && audio.isBluetoothScoAvailableOffCall();
        if (!needSco || scoConnected || audio.isBluetoothScoOn() && attempt >= 2
                || attempt >= 8) {
            applyRouting(); // re-fijar justo antes de sonar
            if (Build.VERSION.SDK_INT >= 28) {
                AudioDeviceInfo p = pickDevice();
                if (p != null) try { mp.setPreferredDevice(p); } catch (Exception ignored) {}
            }
            try { mp.start(); } catch (Exception e) { status = "Error start: " + e.getMessage(); }
            playing = true;
            startTicker();
            updateNotification();
            refreshDebug();
            broadcast();
            return;
        }
        status = "Esperando SCO audifonos… (" + attempt + ")";
        refreshDebug(); broadcast();
        handler.postDelayed(() -> waitScoThenStart(mp, attempt + 1), 500);
    }

    private AudioAttributes buildAttrs() {
        return new AudioAttributes.Builder()
                .setUsage(voiceMode
                        ? AudioAttributes.USAGE_VOICE_COMMUNICATION
                        : AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    private void applySpeed() {
        if (player == null) return;
        try { player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed)); }
        catch (Exception ignored) {}
    }

    private void cycleSpeed() {
        float[] steps = {1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 0.85f};
        int i = 0;
        for (int k = 0; k < steps.length; k++) if (steps[k] == speed) i = k;
        speed = steps[(i + 1) % steps.length];
        applySpeed(); broadcast();
    }

    private void toggle(boolean play) {
        if (player == null) { broadcast(); return; }
        try {
            if (play) {
                applyRouting();
                handler.postDelayed(() -> {
                    try { if (player != null) player.start(); } catch (Exception ignored) {}
                    playing = true; startTicker(); refreshDebug(); broadcast();
                }, voiceMode ? 700 : 0);
            } else {
                player.pause(); playing = false; savePos(curUrl, safePos());
            }
        } catch (Exception ignored) {}
        updateNotification(); refreshDebug(); broadcast();
    }

    private void seekBy(int delta) { seekTo(safePos() + delta); }
    private void seekTo(int pos) {
        if (player == null) return;
        try { player.seekTo(Math.max(0, pos)); positionMs = Math.max(0, pos); } catch (Exception ignored) {}
        broadcast();
    }
    private int safePos() {
        try { return player != null ? player.getCurrentPosition() : positionMs; }
        catch (Exception e) { return positionMs; }
    }

    private void startTicker() {
        stopTicker();
        ticker = new Runnable() {
            @Override public void run() {
                if (player != null) {
                    positionMs = safePos();
                    try { durationMs = player.getDuration(); } catch (Exception ignored) {}
                    if (playing && positionMs % 5000 < 1100) savePos(curUrl, positionMs);
                    // re-asercion: si la ruta de comunicacion ya no es el
                    // audifono elegido (el coche la robo), volver a fijarla
                    if (playing && voiceMode && Build.VERSION.SDK_INT >= 31) {
                        try {
                            AudioDeviceInfo cur = audio.getCommunicationDevice();
                            AudioDeviceInfo want = pickDevice();
                            if (want != null && (cur == null || cur.getId() != want.getId())) {
                                Log.i("PodcastVoz", "reassert route -> " + want.getProductName());
                                applyRouting();
                            }
                        } catch (Exception ignored) {}
                    }
                    updateSession();
                    refreshDebug();
                    broadcast();
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(ticker);
    }
    private void stopTicker() { if (ticker != null) handler.removeCallbacks(ticker); }

    // ---------- debug ----------
    static String typeName(int t) {
        switch (t) {
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE: return "EARPIECE";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "SPEAKER";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "WIRED_HEADSET";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: return "WIRED_HP";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "BT_SCO";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return "BT_A2DP";
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "USB_HEADSET";
            case AudioDeviceInfo.TYPE_HEARING_AID: return "HEARING_AID";
            case AudioDeviceInfo.TYPE_BLE_HEADSET: return "BLE_HEADSET";
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: return "BLE_SPEAKER";
            case AudioDeviceInfo.TYPE_REMOTE_SUBMIX: return "REMOTE_SUBMIX(AA)";
            default: return "TYPE_" + t;
        }
    }

    void refreshDebug() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("v4 modo=").append(routeMode == 0 ? "VOZ" : routeMode == 1 ? "VOZ+CALL" : "MEDIA")
              .append(" audioMode=").append(audio.getMode())
              .append(" speaker=").append(audio.isSpeakerphoneOn())
              .append("\nSCO avail=").append(audio.isBluetoothScoAvailableOffCall())
              .append(" scoOn=").append(audio.isBluetoothScoOn())
              .append(" scoConn=").append(scoConnected)
              .append(" btA2dp=").append(audio.isBluetoothA2dpOn());
            if (!preferredName.isEmpty()) sb.append("\nforzado=").append(preferredName);
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo cur = audio.getCommunicationDevice();
                sb.append("\ncommDevice=").append(cur == null ? "null"
                        : cur.getProductName() + " [" + typeName(cur.getType()) + " id=" + cur.getId() + "]");
                sb.append("\n-- comm devices --");
                for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
                    sb.append("\n").append(d.getId()).append(" ")
                      .append(typeName(d.getType())).append(" ")
                      .append(d.getProductName())
                      .append(" score=").append(score(d));
                }
            }
            sb.append("\n-- outputs --");
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                sb.append("\n").append(d.getId()).append(" ")
                  .append(typeName(d.getType())).append(" ")
                  .append(d.getProductName());
            }
            if (player != null && Build.VERSION.SDK_INT >= 28) {
                try {
                    AudioDeviceInfo r = player.getRoutedDevice();
                    sb.append("\nrouted=").append(r == null ? "null"
                            : r.getProductName() + " [" + typeName(r.getType()) + "]");
                } catch (Exception ignored) {}
            }
            debug = sb.toString();
        } catch (Exception e) {
            debug = "debug error: " + e.getMessage();
        }
    }

    private void updateSession() {
        if (session == null) return;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                        PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        positionMs, speed)
                .build());
    }

    private int savedPos(String url) {
        return getSharedPreferences("pos", MODE_PRIVATE).getInt("p_" + url.hashCode(), 0);
    }
    private void savePos(String url, int pos) {
        if (url == null || url.isEmpty()) return;
        getSharedPreferences("pos", MODE_PRIVATE).edit().putInt("p_" + url.hashCode(), pos).apply();
    }

    private void releasePlayer() {
        stopTicker();
        if (player != null) {
            try { savePos(curUrl, safePos()); } catch (Exception ignored) {}
            try { player.stop(); } catch (Exception ignored) {}
            player.release(); player = null;
        }
    }

    private void stopAll() {
        savePos(curUrl, safePos());
        playing = false; running = false; status = "Detenido";
        releasePlayer();
        releaseVoiceRouting();
        try { if (focusReq != null) audio.abandonAudioFocusRequest(focusReq); }
        catch (Exception ignored) {}
        refreshDebug();
        broadcast();
        stopForeground(true);
        stopSelf();
    }

    private Notification buildNotification() {
        String ch = "podcastvoz";
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ch) == null) {
            nm.createNotificationChannel(new NotificationChannel(ch, "Podcast Voz", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent togglePi = PendingIntent.getService(this, 1,
                new Intent(this, PlaybackService.class).setAction(ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopPi = PendingIntent.getService(this, 2,
                new Intent(this, PlaybackService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, ch)
                .setContentTitle(curShow == null ? "Podcast Voz" : curShow)
                .setContentText(curTitle == null ? "" : curTitle)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, playing ? "Pausa" : "Play", togglePi).build())
                .addAction(new Notification.Action.Builder(null, "Parar", stopPi).build())
                .build();
    }
    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(1, buildNotification());
        } catch (Exception ignored) {}
    }

    private void broadcast() { sendBroadcast(new Intent(BROADCAST).setPackage(getPackageName())); }

    @Override public void onDestroy() {
        releasePlayer();
        releaseVoiceRouting();
        try { unregisterReceiver(scoReceiver); } catch (Exception ignored) {}
        if (session != null) { session.setActive(false); session.release(); }
        running = false; playing = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
