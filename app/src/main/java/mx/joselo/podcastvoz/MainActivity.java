package mx.joselo.podcastvoz;

import android.app.Activity;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Xml;
import android.view.*;
import android.widget.*;

import org.xmlpull.v1.XmlPullParser;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * v4: Mix aleatorio entre los 5 podcasts + descartar escuchados
 * (auto al terminar, boton "Ya lo escuche", ocultar en listas).
 * v3: interfaz premium AMOLED. Portadas reales, tarjetas, lista de
 * episodios con fecha/duración/progreso y reproductor grande con barra.
 * El ruteo de voz vive en PlaybackService y NO se toca aquí:
 * canal VOZ -> Redmi Buds (Llamadas activado), no bocinas del GAC.
 */
public class MainActivity extends Activity {
    static final int BG = Color.BLACK;
    static final int CARD = Color.rgb(17, 17, 19);
    static final int CARD2 = Color.rgb(26, 26, 30);
    static final int LINE = Color.rgb(42, 42, 48);
    static final int TXT = Color.WHITE;
    static final int SUB = Color.rgb(168, 168, 176);
    static final int DIM = Color.rgb(110, 110, 118);
    static final int ACCENT = Color.rgb(0, 230, 118);

    private LinearLayout root, listBox, deviceBox;
    private TextView statusTv, nowShowTv, nowTitleTv, timeNowTv, timeDurTv, debugTv;
    private ImageView nowCover;
    private Button playBtn, speedBtn, modeBtn, debugBtn;
    private SeekBar seekBar;
    private boolean userSeeking = false;
    private BroadcastReceiver receiver;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastDeviceSig = "";
    private Shows.Show currentShow = null;
    private List<Ep> currentEps = new ArrayList<>();
    private String epFilter = "";

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Map<String, Bitmap> coverCache = new ConcurrentHashMap<>();

    static class Ep {
        String title, url, date, duration, image;
        int durationSec = 0;
        Shows.Show show; // para el Mix
    }
    // v4 Mix
    private List<Ep> mixPool = null;
    private boolean mixLoading = false;
    private long handledFinishAt = 0;
    private Button mixBtn, heardBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestRuntimePerms();
        buildUi();
        showShows();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { refreshPlayer(); }
        };
        registerReceiver(receiver, new IntentFilter(PlaybackService.BROADCAST),
                Build.VERSION.SDK_INT >= 33 ? RECEIVER_NOT_EXPORTED : 0);
        handler.postDelayed(new Runnable() {
            @Override public void run() { refreshPlayer(); handler.postDelayed(this, 1000); }
        }, 600);
    }

    private void requestRuntimePerms() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) need.add(android.Manifest.permission.POST_NOTIFICATIONS);
        if (Build.VERSION.SDK_INT >= 31) need.add(android.Manifest.permission.BLUETOOTH_CONNECT);
        need.add(android.Manifest.permission.RECORD_AUDIO);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 7);
    }

    // ---------- helpers de diseño ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable roundStroke(int color, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private GradientDrawable grad(int c1, int c2, int radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Drawable ripple(Drawable bg) {
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), bg, null);
    }

    private TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lpM(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private Button chip(String text, int bg, int fg, float size) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(size);
        btn.setTextColor(fg);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(false);
        btn.setBackground(ripple(round(bg, 999)));
        btn.setPadding(dp(14), dp(8), dp(14), dp(8));
        btn.setMinHeight(dp(44));
        btn.setStateListAnimator(null);
        return btn;
    }

    // ---------- portadas ----------
    private void loadCover(String url, ImageView iv, int accent, String initials) {
        iv.setBackground(grad(darken(accent), CARD2, 18));
        Bitmap cached = coverCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageBitmap(placeholder(initials, accent));
        io.execute(() -> {
            Bitmap bmp = fetchBitmap(url);
            if (bmp != null) {
                Bitmap rounded = roundedSquare(bmp);
                coverCache.put(url, rounded);
                runOnUiThread(() -> iv.setImageBitmap(rounded));
            }
        });
    }

    private int darken(int c) {
        return Color.rgb((int) (Color.red(c) * 0.35f),
                (int) (Color.green(c) * 0.35f), (int) (Color.blue(c) * 0.35f));
    }

    private Bitmap placeholder(String initials, int accent) {
        int s = 400;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, s, s, darken(accent), Color.rgb(10, 10, 12),
                Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, s, s, p);
        p.setShader(null);
        p.setColor(accent);
        p.setTextSize(150);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        cv.drawText(initials, s / 2f, s / 2f + 55, p);
        return bmp;
    }

    private Bitmap fetchBitmap(String url) {
        try {
            File dir = new File(getFilesDir(), "covers");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, url.hashCode() + ".img");
            byte[] data;
            if (f.exists() && f.length() > 1000) {
                data = readAll(new FileInputStream(f));
            } else {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "PodcastVoz/4.0 Android");
                conn.setInstanceFollowRedirects(true);
                data = readAll(conn.getInputStream());
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= 500) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        try (InputStream src = in) {
            while ((n = src.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private Bitmap roundedSquare(Bitmap src) {
        int s = Math.min(src.getWidth(), src.getHeight());
        Bitmap sq = Bitmap.createBitmap(src,
                (src.getWidth() - s) / 2, (src.getHeight() - s) / 2, s, s);
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float r = s * 0.09f;
        cv.drawRoundRect(new RectF(0, 0, s, s), r, r, p);
        return out;
    }

    private String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.split(" ")) {
            if (!w.isEmpty() && sb.length() < 2) sb.append(w.charAt(0));
        }
        return sb.toString();
    }

    // ---------- pantalla ----------
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(14), dp(18), dp(28));
        scroll.addView(root);

        // Encabezado
        TextView chipTop = tv("🎧  AUDÍFONOS · CANAL DE VOZ", 11, ACCENT, true);
        chipTop.setBackground(round(Color.rgb(0, 40, 24), 999));
        chipTop.setPadding(dp(12), dp(6), dp(12), dp(6));
        chipTop.setLayoutParams(lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(chipTop);

        TextView title = tv("Podcast Voz", 36, TXT, true);
        title.setPadding(0, dp(8), 0, 0);
        root.addView(title);

        statusTv = tv("Tu podcast en tus audífonos, no en las bocinas del coche.",
                14, SUB, false);
        statusTv.setPadding(0, dp(2), 0, dp(16));
        root.addView(statusTv);

        root.addView(buildPlayerCard());
        root.addView(buildRouteCard());

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        setContentView(scroll);
    }

    private View buildPlayerCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundStroke(CARD, 26, LINE, 1));
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        card.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        nowCover = new ImageView(this);
        nowCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        nowCover.setLayoutParams(lp(dp(88), dp(88)));
        nowCover.setImageBitmap(placeholder("🎧", ACCENT));
        top.addView(nowCover);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        tp.setMargins(dp(16), 0, 0, 0);
        texts.setLayoutParams(tp);

        nowShowTv = tv("ELIGE UN PODCAST", 12, ACCENT, true);
        nowShowTv.setLetterSpacing(0.08f);
        texts.addView(nowShowTv);

        nowTitleTv = tv("Toca una tarjeta y dale play 👇", 19, TXT, true);
        nowTitleTv.setMaxLines(3);
        nowTitleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowTitleTv.setPadding(0, dp(4), 0, 0);
        texts.addView(nowTitleTv);
        top.addView(texts);
        card.addView(top);

        // Barra de progreso
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgress(0);
        seekBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(52, 52, 58)));
        seekBar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        seekBar.setPadding(dp(2), dp(16), dp(2), dp(2));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && PlaybackService.durationMs > 0) {
                    timeNowTv.setText(fmt((int) (PlaybackService.durationMs * progress / 1000f)));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (PlaybackService.durationMs > 0) {
                    Intent i = new Intent(MainActivity.this, PlaybackService.class)
                            .setAction(PlaybackService.ACTION_SEEK_TO);
                    i.putExtra("pos", (int) (PlaybackService.durationMs * sb.getProgress() / 1000f));
                    startService(i);
                    handler.postDelayed(MainActivity.this::refreshPlayer, 350);
                }
            }
        });
        card.addView(seekBar);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        timeNowTv = tv("0:00", 13, SUB, true);
        timeDurTv = tv("0:00", 13, DIM, false);
        timeDurTv.setGravity(Gravity.END);
        LinearLayout.LayoutParams half = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        half.weight = 1;
        timeNowTv.setLayoutParams(half);
        LinearLayout.LayoutParams half2 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        half2.weight = 1;
        timeDurTv.setLayoutParams(half2);
        times.addView(timeNowTv);
        times.addView(timeDurTv);
        card.addView(times);

        // Controles grandes
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(12), 0, dp(6));

        Button back = roundControl("⏪\n-15s", 64, CARD2, TXT, 15);
        back.setOnClickListener(v -> seekBy(-15000));
        controls.addView(back);

        playBtn = new Button(this);
        playBtn.setText("▶");
        playBtn.setTextSize(34);
        playBtn.setTextColor(Color.BLACK);
        playBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playBtn.setAllCaps(false);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(ACCENT);
        playBtn.setBackground(ripple(playBg));
        playBtn.setStateListAnimator(null);
        LinearLayout.LayoutParams pp = lp(dp(86), dp(86));
        pp.setMargins(dp(22), 0, dp(22), 0);
        playBtn.setLayoutParams(pp);
        playBtn.setOnClickListener(v -> svc(PlaybackService.ACTION_TOGGLE));
        controls.addView(playBtn);

        Button fwd = roundControl("+30s\n⏩", 64, CARD2, TXT, 15);
        fwd.setOnClickListener(v -> seekBy(30000));
        controls.addView(fwd);
        card.addView(controls);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER);
        speedBtn = chip("1.0x", CARD2, TXT, 14);
        speedBtn.setOnClickListener(v -> svc(PlaybackService.ACTION_SPEED));
        modeBtn = chip("Modo VOZ 🎧", Color.rgb(0, 45, 38), ACCENT, 14);
        modeBtn.setOnClickListener(v -> svc(PlaybackService.ACTION_MODE));
        Button stop = chip("⏹ Parar", CARD2, Color.rgb(255, 120, 120), 14);
        stop.setOnClickListener(v -> svc(PlaybackService.ACTION_STOP));
        LinearLayout.LayoutParams cp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.setMargins(dp(4), dp(6), dp(4), 0);
        speedBtn.setLayoutParams(cp);
        LinearLayout.LayoutParams cp2 = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cp2.setMargins(dp(4), dp(6), dp(4), 0);
        modeBtn.setLayoutParams(cp2);
        LinearLayout.LayoutParams cp3 = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cp3.setMargins(dp(4), dp(6), dp(4), 0);
        stop.setLayoutParams(cp3);
        chips.addView(speedBtn);
        chips.addView(modeBtn);
        chips.addView(stop);
        card.addView(chips);

        // v4: Mix aleatorio + Ya lo escuché
        LinearLayout chips2 = new LinearLayout(this);
        chips2.setOrientation(LinearLayout.HORIZONTAL);
        chips2.setGravity(Gravity.CENTER);
        mixBtn = chip("🔀 Mix aleatorio", Color.rgb(0, 60, 32), ACCENT, 15);
        mixBtn.setOnClickListener(v -> startMix());
        heardBtn = chip("✓ Ya lo escuché", CARD2, TXT, 15);
        heardBtn.setOnClickListener(v -> markCurrentHeard());
        LinearLayout.LayoutParams m1 = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        m1.setMargins(dp(4), dp(10), dp(4), 0);
        mixBtn.setLayoutParams(m1);
        LinearLayout.LayoutParams m2 = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        m2.setMargins(dp(4), dp(10), dp(4), 0);
        heardBtn.setLayoutParams(m2);
        chips2.addView(mixBtn);
        chips2.addView(heardBtn);
        card.addView(chips2);

        return card;
    }

    private Button roundControl(String text, int sizeDp, int bg, int fg, float textSize) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(textSize);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(bg);
        g.setStroke(dp(1), LINE);
        b.setBackground(ripple(g));
        b.setStateListAnimator(null);
        b.setLayoutParams(lp(dp(sizeDp), dp(sizeDp)));
        b.setPadding(0, 0, 0, 0);
        return b;
    }

    private View buildRouteCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundStroke(CARD, 22, LINE, 1));
        card.setPadding(dp(16), dp(14), dp(16), dp(12));
        card.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 20));

        TextView h = tv("🎧  Ruta de audio", 16, TXT, true);
        card.addView(h);
        TextView s = tv("Si no suena en tus audífonos, tócalos aquí para forzarlos (no el coche).",
                13, SUB, false);
        s.setPadding(0, dp(3), 0, dp(8));
        card.addView(s);

        deviceBox = new LinearLayout(this);
        deviceBox.setOrientation(LinearLayout.VERTICAL);
        card.addView(deviceBox);

        debugBtn = chip("Diagnóstico ▾", CARD2, SUB, 13);
        LinearLayout.LayoutParams dpLp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dpLp.setMargins(0, dp(10), 0, 0);
        debugBtn.setLayoutParams(dpLp);
        debugBtn.setOnClickListener(v -> {
            boolean show = debugTv.getVisibility() != View.VISIBLE;
            debugTv.setVisibility(show ? View.VISIBLE : View.GONE);
            debugBtn.setText(show ? "Diagnóstico ▴" : "Diagnóstico ▾");
        });
        card.addView(debugBtn);

        debugTv = tv("", 11, ACCENT, false);
        debugTv.setTypeface(Typeface.MONOSPACE);
        debugTv.setBackground(round(Color.rgb(6, 18, 10), 14));
        debugTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        debugTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams dbgLp = lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dbgLp.setMargins(0, dp(10), 0, dp(4));
        debugTv.setLayoutParams(dbgLp);
        card.addView(debugTv);

        return card;
    }

    private void svc(String action) {
        startService(new Intent(this, PlaybackService.class).setAction(action));
        handler.postDelayed(this::refreshPlayer, 300);
    }

    private void seekBy(int delta) {
        Intent i = new Intent(this, PlaybackService.class)
                .setAction(PlaybackService.ACTION_SEEK);
        i.putExtra("delta", delta);
        startService(i);
        handler.postDelayed(this::refreshPlayer, 300);
    }

    // ---------- inicio: tarjetas ----------
    private void showShows() {
        currentShow = null;
        currentEps = new ArrayList<>();
        epFilter = "";
        listBox.removeAllViews();

        TextView h = tv("Mis podcasts", 24, TXT, true);
        listBox.addView(h);
        TextView s = tv("Toca uno y elige episodio. Todo sale a tus audífonos.",
                14, SUB, false);
        s.setPadding(0, dp(2), 0, dp(14));
        listBox.addView(s);

        listBox.addView(mixCard());

        // Destacado: Los Resolvedores, tarjeta ancha
        listBox.addView(featuredCard(Shows.ALL[0]));

        // Cuadrícula 2 x 2 con el resto
        for (int i = 1; i < Shows.ALL.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(gridCard(Shows.ALL[i], true));
            if (i + 1 < Shows.ALL.length) row.addView(gridCard(Shows.ALL[i + 1], false));
            else {
                View spacer = new View(this);
                LinearLayout.LayoutParams sp = lp(0, 1);
                sp.weight = 1;
                sp.setMargins(dp(6), 0, 0, 0);
                spacer.setLayoutParams(sp);
                row.addView(spacer);
            }
            listBox.addView(row);
        }

        TextView note = tv("El canal de voz suena más bajito y mono que Spotify: " +
                "es el precio de que Android Auto no se lo lleve a las bocinas del GAC. Sin root.",
                13, DIM, false);
        note.setPadding(dp(4), dp(16), dp(4), dp(8));
        listBox.addView(note);
    }

    // ---------- v4 Mix aleatorio ----------
    private View mixCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(ripple(grad(Color.rgb(0, 70, 38), Color.rgb(28, 10, 48), 24)));
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 12));
        card.setClickable(true);
        card.setOnClickListener(v -> startMix());

        TextView icon = tv("🔀", 40, TXT, true);
        card.addView(icon);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        tp.setMargins(dp(16), 0, dp(8), 0);
        texts.setLayoutParams(tp);
        texts.addView(tv("Mix aleatorio", 23, TXT, true));
        TextView sub = tv("Un episodio al azar de tus 5 podcasts. " +
                "Los escuchados se descartan solos y no se repiten.", 14, SUB, false);
        sub.setPadding(0, dp(3), 0, 0);
        texts.addView(sub);
        int heard = Listened.count(this);
        if (heard > 0) {
            TextView c = tv("✓ " + heard + " descartado" + (heard == 1 ? "" : "s") + " hasta hoy",
                    13, ACCENT, true);
            c.setPadding(0, dp(6), 0, 0);
            texts.addView(c);
        }
        card.addView(texts);
        card.addView(tv("▶", 26, ACCENT, true));
        return card;
    }

    private void startMix() {
        PlaybackService.mixMode = true;
        if (mixPool != null && !mixPool.isEmpty()) { playNextMix(); return; }
        if (mixLoading) { toast("Cargando el Mix…"); return; }
        mixLoading = true;
        statusTv.setText("🔀 Cargando tus 5 podcasts para el Mix…");
        if (mixBtn != null) mixBtn.setText("🔀 Cargando…");
        io.execute(() -> {
            List<Ep> pool = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Shows.Show show : Shows.ALL) {
                try {
                    for (Ep e : fetchFeed(show)) {
                        e.show = show;
                        if (seen.add(e.url)) pool.add(e); // Resolvedores gana el duplicado
                    }
                } catch (Exception ignored) {}
            }
            runOnUiThread(() -> {
                mixLoading = false;
                if (mixBtn != null) mixBtn.setText("🔀 Mix aleatorio");
                if (pool.isEmpty()) {
                    statusTv.setText("No se pudo cargar el Mix (¿sin datos?).");
                    toast("Sin datos para el Mix");
                    return;
                }
                mixPool = pool;
                playNextMix();
            });
        });
    }

    private void playNextMix() {
        if (mixPool == null) { startMix(); return; }
        List<Ep> cand = new ArrayList<>();
        for (Ep e : mixPool) {
            if (Listened.is(this, e.url)) continue;
            if (e.url.equals(PlaybackService.curUrl) && PlaybackService.playing) continue;
            cand.add(e);
        }
        if (cand.isEmpty()) {
            PlaybackService.mixMode = false;
            statusTv.setText("🎉 Ya escuchaste todo el Mix. Desmarca alguno en su lista si quieres repetir.");
            toast("Mix terminado 🎉");
            return;
        }
        Ep pick = cand.get(new Random().nextInt(cand.size()));
        statusTv.setText("🔀 Mix · quedan " + cand.size() + " sin escuchar");
        fromMix = true;
        playEpisode(pick.show, pick);
    }

    private void markCurrentHeard() {
        String url = PlaybackService.curUrl;
        if (url == null || url.isEmpty()) { toast("Primero dale play a algo"); return; }
        Listened.mark(this, url);
        toast("✓ Descartado, no te lo vuelvo a dar");
        if (PlaybackService.mixMode) {
            playNextMix();
        } else {
            svc(PlaybackService.ACTION_STOP);
            statusTv.setText("✓ Descartado. Elige otro episodio.");
        }
        if (currentShow != null) renderEpisodes();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private View featuredCard(Shows.Show show) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(ripple(roundStroke(CARD, 24, darken(show.accent), 1)));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 12));
        card.setClickable(true);
        card.setOnClickListener(v -> loadShow(show));

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setLayoutParams(lp(dp(104), dp(104)));
        loadCover(show.artwork, cover, show.accent, initials(show.name));
        card.addView(cover);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        tp.setMargins(dp(16), 0, dp(8), 0);
        texts.setLayoutParams(tp);

        TextView badge = tv("★  TU FAVORITO", 11, show.accent, true);
        badge.setLetterSpacing(0.08f);
        texts.addView(badge);
        TextView name = tv(titleCase(show.name), 23, TXT, true);
        name.setPadding(0, dp(4), 0, 0);
        texts.addView(name);
        TextView tag = tv(show.tagline, 14, SUB, false);
        tag.setPadding(0, dp(3), 0, 0);
        texts.addView(tag);
        card.addView(texts);

        TextView arrow = tv("›", 34, show.accent, true);
        card.addView(arrow);
        return card;
    }

    private View gridCard(Shows.Show show, boolean left) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ripple(roundStroke(CARD, 24, LINE, 1)));
        card.setPadding(dp(12), dp(12), dp(12), dp(14));
        LinearLayout.LayoutParams cp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.weight = 1;
        cp.setMargins(left ? 0 : dp(6), 0, left ? dp(6) : 0, dp(12));
        card.setLayoutParams(cp);
        card.setClickable(true);
        card.setOnClickListener(v -> loadShow(show));

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int w = getResources().getDisplayMetrics().widthPixels;
        int coverSize = (w - dp(18 * 2 + 12 + 24 * 2)) / 2;
        cover.setLayoutParams(lp(coverSize, coverSize));
        loadCover(show.artwork, cover, show.accent, initials(show.name));
        card.addView(cover);

        View accentBar = new View(this);
        accentBar.setBackground(round(show.accent, 999));
        LinearLayout.LayoutParams ab = lp(dp(36), dp(4));
        ab.setMargins(dp(2), dp(12), 0, dp(8));
        accentBar.setLayoutParams(ab);
        card.addView(accentBar);

        TextView name = tv(titleCase(show.name), 17, TXT, true);
        name.setMaxLines(2);
        name.setMinLines(2);
        card.addView(name);

        TextView tag = tv(show.tagline, 13, SUB, false);
        tag.setMaxLines(2);
        tag.setPadding(0, dp(3), 0, 0);
        card.addView(tag);
        return card;
    }

    private String titleCase(String s) {
        String[] words = s.toLowerCase(Locale.ROOT).split(" ");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            if (w.length() <= 2 && !w.equals("la") && !w.equals("el") && !w.equals("se")) {
                sb.append(w);
            } else {
                sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return sb.toString();
    }

    // ---------- episodios ----------
    private void loadShow(Shows.Show show) {
        currentShow = show;
        epFilter = "";
        listBox.removeAllViews();

        Button back = chip("‹  Podcasts", CARD2, TXT, 15);
        back.setLayoutParams(lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        back.setOnClickListener(v -> showShows());
        listBox.addView(back);

        // Hero del podcast
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setBackground(grad(darken(show.accent), CARD, 24));
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 14, 0, 14));

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setLayoutParams(lp(dp(96), dp(96)));
        loadCover(show.artwork, cover, show.accent, initials(show.name));
        hero.addView(cover);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        tp.setMargins(dp(16), 0, 0, 0);
        texts.setLayoutParams(tp);
        TextView name = tv(titleCase(show.name), 24, TXT, true);
        texts.addView(name);
        TextView tag = tv(show.tagline, 14, SUB, false);
        tag.setPadding(0, dp(3), 0, 0);
        texts.addView(tag);
        TextView count = tv("Cargando episodios…", 13, show.accent, true);
        count.setPadding(0, dp(8), 0, 0);
        texts.addView(count);
        hero.addView(texts);
        listBox.addView(hero);

        // Buscador
        EditText search = new EditText(this);
        search.setHint("Buscar episodio…");
        search.setHintTextColor(DIM);
        search.setTextColor(TXT);
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setBackground(roundStroke(CARD, 999, LINE, 1));
        search.setPadding(dp(20), dp(13), dp(20), dp(13));
        search.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                epFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                renderEpisodes();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        listBox.addView(search);

        // v4: ocultar escuchados (persistente, default sí)
        Button hideBtn = chip(hideHeard() ? "🙈 Ocultando escuchados" : "👁 Mostrando escuchados",
                CARD2, SUB, 14);
        hideBtn.setLayoutParams(lpM(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
        hideBtn.setOnClickListener(v -> {
            getSharedPreferences("prefs", MODE_PRIVATE).edit()
                    .putBoolean("hideHeard", !hideHeard()).apply();
            hideBtn.setText(hideHeard() ? "🙈 Ocultando escuchados" : "👁 Mostrando escuchados");
            renderEpisodes();
        });
        listBox.addView(hideBtn);

        LinearLayout epsBox = new LinearLayout(this);
        epsBox.setOrientation(LinearLayout.VERTICAL);
        epsBox.setTag("epsBox");
        listBox.addView(epsBox);

        TextView loading = tv("Cargando episodios…", 16, SUB, false);
        loading.setGravity(Gravity.CENTER);
        loading.setPadding(0, dp(24), 0, dp(24));
        epsBox.addView(loading);

        io.execute(() -> {
            try {
                List<Ep> eps = fetchFeed(show);
                runOnUiThread(() -> {
                    if (currentShow != show) return;
                    currentEps = eps;
                    int unheard = 0;
                    for (Ep e : eps) if (!Listened.is(this, e.url)) unheard++;
                    count.setText(eps.size() + " episodios · " + unheard + " sin escuchar");
                    renderEpisodes();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (currentShow != show) return;
                    count.setText("Sin conexión");
                    loading.setText("No se pudo cargar. Revisa tus datos y vuelve a entrar.\n"
                            + ex.getMessage());
                });
            }
        });
    }

    private void renderEpisodes() {
        if (currentShow == null) return;
        LinearLayout epsBox = listBox.findViewWithTag("epsBox");
        if (epsBox == null) return;
        epsBox.removeAllViews();
        int shown = 0;
        for (Ep e : currentEps) {
            if (hideHeard() && Listened.is(this, e.url)
                    && !e.url.equals(PlaybackService.curUrl)) continue;
            if (!epFilter.isEmpty()
                    && !e.title.toLowerCase(Locale.ROOT).contains(epFilter)) continue;
            if (shown >= 80) break;
            epsBox.addView(episodeCard(currentShow, e));
            shown++;
        }
        if (shown == 0) {
            TextView none = tv(currentEps.isEmpty()
                    ? "Sin episodios (¿sin datos?)"
                    : hideHeard() ? "Todo escuchado aquí 🎉 (toca 👁 para verlos)"
                    : "Nada con ese nombre.",
                    16, SUB, false);
            none.setGravity(Gravity.CENTER);
            none.setPadding(0, dp(24), 0, dp(24));
            epsBox.addView(none);
        }
    }

    private View episodeCard(Shows.Show show, Ep e) {
        boolean isCurrent = e.url != null && e.url.equals(PlaybackService.curUrl);
        boolean heard = Listened.is(this, e.url);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(ripple(roundStroke(
                isCurrent ? Color.rgb(10, 32, 20) : CARD, 20,
                isCurrent ? show.accent : LINE, 1)));
        card.setPadding(dp(14), dp(14), dp(12), dp(14));
        card.setLayoutParams(lpM(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 10));
        card.setClickable(true);
        card.setOnClickListener(v -> playEpisode(show, e));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.weight = 1;
        tp.setMargins(0, 0, dp(12), 0);
        texts.setLayoutParams(tp);

        String meta = heard ? "✓ Ya lo escuchaste" : prettyDate(e.date);
        if (e.durationSec > 0) meta += (meta.isEmpty() ? "" : "  ·  ") + prettyDur(e.durationSec);
        if (isCurrent) meta = (PlaybackService.playing ? "▶ Sonando" : "⏸ En pausa")
                + (meta.isEmpty() ? "" : "  ·  " + meta);
        if (!meta.isEmpty()) {
            TextView metaTv = tv(meta, 12, isCurrent ? show.accent : DIM, true);
            metaTv.setLetterSpacing(0.04f);
            texts.addView(metaTv);
        }

        TextView title = tv(e.title, 16, heard && !isCurrent ? DIM : TXT, true);
        title.setMaxLines(3);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(0, dp(3), 0, 0);
        texts.addView(title);

        int saved = savedPos(e.url);
        if (saved > 5000 && e.durationSec > 0) {
            int pct = Math.min(100, saved / 10 / e.durationSec);
            TextView prog = tv("Vas en " + fmt(saved) + "  ·  " + pct + "%", 13, show.accent, true);
            prog.setPadding(0, dp(6), 0, 0);
            texts.addView(prog);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(pct);
            bar.setProgressTintList(ColorStateList.valueOf(show.accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(52, 52, 58)));
            LinearLayout.LayoutParams bp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            bp.setMargins(0, dp(6), dp(24), 0);
            bar.setLayoutParams(bp);
            texts.addView(bar);
        }
        // v4: descartar / deshacer sin reproducir
        Button heardChip = chip(heard ? "↩ Deshacer descarte" : "✓ Ya lo escuché",
                heard ? CARD2 : Color.rgb(0, 45, 38), heard ? SUB : ACCENT, 13);
        LinearLayout.LayoutParams hcp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hcp.setMargins(0, dp(8), 0, 0);
        heardChip.setLayoutParams(hcp);
        heardChip.setOnClickListener(v -> {
            if (Listened.is(this, e.url)) {
                Listened.unmark(this, e.url);
                toast("↩ Vuelve a tus listas");
            } else {
                Listened.mark(this, e.url);
                toast("✓ Descartado");
                if (e.url.equals(PlaybackService.curUrl)) {
                    if (PlaybackService.mixMode) { renderEpisodes(); playNextMix(); return; }
                    svc(PlaybackService.ACTION_STOP);
                }
            }
            renderEpisodes();
        });
        texts.addView(heardChip);
        card.addView(texts);

        Button play = roundControl(isCurrent && PlaybackService.playing ? "⏸" : "▶",
                52, isCurrent ? show.accent : CARD2,
                isCurrent ? Color.BLACK : TXT, 20);
        play.setOnClickListener(v -> {
            if (isCurrent) svc(PlaybackService.ACTION_TOGGLE);
            else playEpisode(show, e);
        });
        card.addView(play);
        return card;
    }

    private boolean hideHeard() {
        return getSharedPreferences("prefs", MODE_PRIVATE).getBoolean("hideHeard", true);
    }

    private int savedPos(String url) {
        if (url == null) return 0;
        return getSharedPreferences("pos", MODE_PRIVATE).getInt("p_" + url.hashCode(), 0);
    }

    private boolean fromMix = false;
    private void playEpisode(Shows.Show show, Ep e) {
        if (!fromMix) PlaybackService.mixMode = false;
        fromMix = false;
        Intent i = new Intent(this, PlaybackService.class)
                .setAction(PlaybackService.ACTION_PLAY);
        i.putExtra("url", e.url);
        i.putExtra("title", e.title);
        i.putExtra("show", show.name);
        i.putExtra("cover", e.image != null ? e.image : show.artwork);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        nowShowTv.setText(show.name);
        nowShowTv.setTextColor(show.accent);
        nowTitleTv.setText(e.title);
        loadCover(e.image != null ? e.image : show.artwork, nowCover,
                show.accent, initials(show.name));
        statusTv.setText("Cargando por canal de voz a tus audífonos…");
        renderEpisodes();
        handler.postDelayed(this::refreshPlayer, 600);
    }

    // ---------- feed RSS ----------
    private List<Ep> fetchFeed(Shows.Show show) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(show.feed).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "PodcastVoz/4.0 Android");
        conn.setInstanceFollowRedirects(true);
        List<Ep> out = new ArrayList<>();
        try (InputStream in = conn.getInputStream()) {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(in, null);
            Ep cur = null;
            String tag = null;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT && out.size() < 300) {
                if (ev == XmlPullParser.START_TAG) {
                    tag = p.getName();
                    if ("item".equals(tag)) cur = new Ep();
                    else if (cur != null && "enclosure".equals(tag)) {
                        String u = p.getAttributeValue(null, "url");
                        if (u != null) cur.url = u;
                    } else if (cur != null && tag != null && tag.endsWith(":image")) {
                        String href = p.getAttributeValue(null, "href");
                        if (href != null) cur.image = href;
                    }
                } else if (ev == XmlPullParser.TEXT && cur != null && tag != null) {
                    String t = p.getText();
                    if (t != null && !t.trim().isEmpty()) {
                        String v = t.trim();
                        if ("title".equals(tag) && cur.title == null) cur.title = v;
                        else if ("pubDate".equals(tag) && cur.date == null) cur.date = v;
                        else if (tag.endsWith(":duration") && cur.duration == null) {
                            cur.duration = v;
                            cur.durationSec = parseDuration(v);
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    if ("item".equals(p.getName()) && cur != null) {
                        if (cur.title != null && cur.url != null) {
                            cur.show = show;
                            if (show.filter == null ||
                                    cur.title.toLowerCase(Locale.ROOT).contains(show.filter)) {
                                out.add(cur);
                            }
                        }
                        cur = null;
                    }
                    tag = null;
                }
                ev = p.next();
            }
        }
        return out;
    }

    private int parseDuration(String v) {
        try {
            if (v.contains(":")) {
                int total = 0;
                for (String part : v.split(":")) total = total * 60 + Integer.parseInt(part.trim());
                return total;
            }
            return (int) Double.parseDouble(v);
        } catch (Exception e) {
            return 0;
        }
    }

    private String prettyDur(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60;
        if (h > 0) return h + " h " + m + " min";
        return Math.max(1, m) + " min";
    }

    private String prettyDate(String pubDate) {
        if (pubDate == null) return "";
        String[] fmts = {"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz",
                "dd MMM yyyy HH:mm:ss Z"};
        for (String f : fmts) {
            try {
                Date d = new SimpleDateFormat(f, Locale.US).parse(pubDate);
                if (d == null) continue;
                String[] meses = {"ene", "feb", "mar", "abr", "may", "jun",
                        "jul", "ago", "sep", "oct", "nov", "dic"};
                Calendar c = Calendar.getInstance();
                c.setTime(d);
                return c.get(Calendar.DAY_OF_MONTH) + " " + meses[c.get(Calendar.MONTH)]
                        + " " + c.get(Calendar.YEAR);
            } catch (Exception ignored) {}
        }
        return pubDate.length() > 16 ? pubDate.substring(0, 16) : pubDate;
    }

    private String fmt(int ms) {
        if (ms <= 0) return "0:00";
        int s = ms / 1000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d",
                s / 3600, (s % 3600) / 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    // ---------- estado del reproductor ----------
    private String lastNowKey = "";

    private void refreshPlayer() {
        if (playBtn == null) return;
        playBtn.setText(PlaybackService.playing ? "⏸" : "▶");
        speedBtn.setText(PlaybackService.speed + "x");
        modeBtn.setText(PlaybackService.routeMode == 0 ? "Modo VOZ 🎧"
                : PlaybackService.routeMode == 1 ? "Modo VOZ+CALL 📞" : "Modo MEDIA 🔊");
        if (!PlaybackService.curTitle.isEmpty()) {
            String key = PlaybackService.curShow + "|" + PlaybackService.curTitle
                    + "|" + PlaybackService.curCover;
            if (!key.equals(lastNowKey)) {
                lastNowKey = key;
                Shows.Show show = Shows.byName(PlaybackService.curShow);
                nowShowTv.setText(PlaybackService.curShow);
                nowShowTv.setTextColor(show != null ? show.accent : ACCENT);
                nowTitleTv.setText(PlaybackService.curTitle);
                String cover = !PlaybackService.curCover.isEmpty()
                        ? PlaybackService.curCover
                        : (show != null ? show.artwork : null);
                if (cover != null) loadCover(cover, nowCover,
                        show != null ? show.accent : ACCENT,
                        initials(PlaybackService.curShow));
            }
            if (!PlaybackService.status.isEmpty()) statusTv.setText(PlaybackService.status);
        }
        int dur = PlaybackService.durationMs;
        int pos = PlaybackService.positionMs;
        if (!userSeeking) {
            seekBar.setProgress(dur > 0 ? (int) (1000f * pos / dur) : 0);
            timeNowTv.setText(fmt(pos));
        }
        timeDurTv.setText(dur > 0 ? "-" + fmt(Math.max(0, dur - pos)) : "0:00");
        if (mixBtn != null) mixBtn.setText(PlaybackService.mixMode
                ? "🔀 Siguiente del Mix" : "🔀 Mix aleatorio");
        // v4: termino un episodio en Mix -> siguiente aleatorio solo
        if (PlaybackService.mixMode && PlaybackService.lastFinishedAt > handledFinishAt
                && !PlaybackService.playing) {
            handledFinishAt = PlaybackService.lastFinishedAt;
            handler.postDelayed(this::playNextMix, 800);
        }
        if (debugTv != null && debugTv.getVisibility() == View.VISIBLE) {
            debugTv.setText(PlaybackService.debug.isEmpty()
                    ? "Dale play a un episodio y aquí verás la ruta real."
                    : PlaybackService.debug);
        }
        refreshDeviceButtons();
    }

    /** Botones para FORZAR un dispositivo de comunicación concreto. */
    private void refreshDeviceButtons() {
        if (deviceBox == null || Build.VERSION.SDK_INT < 31) return;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            List<android.media.AudioDeviceInfo> devs =
                    am.getAvailableCommunicationDevices();
            StringBuilder sig = new StringBuilder();
            for (android.media.AudioDeviceInfo d : devs)
                sig.append(d.getId()).append(':').append(d.getProductName()).append(';');
            sig.append('|').append(PlaybackService.preferredName);
            if (sig.toString().equals(lastDeviceSig)) return;
            lastDeviceSig = sig.toString();
            deviceBox.removeAllViews();
            if (devs.isEmpty()) {
                deviceBox.addView(tv("Sin dispositivos de voz detectados. " +
                        "Conecta tus audífonos y activa “Llamadas” en su Bluetooth.",
                        13, SUB, false));
                return;
            }
            for (android.media.AudioDeviceInfo d : devs) {
                String name = String.valueOf(d.getProductName());
                boolean forced = name.equals(PlaybackService.preferredName);
                boolean car = PlaybackService.looksLikeCar(name);
                Button b = chip((forced ? "✅ " : car ? "🚗 " : "🎧 ") + name + "  ["
                        + PlaybackService.typeName(d.getType()) + "]",
                        forced ? Color.rgb(0, 90, 48) : CARD2,
                        forced ? TXT : SUB, 15);
                LinearLayout.LayoutParams bp = lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                bp.setMargins(0, dp(4), 0, dp(4));
                b.setLayoutParams(bp);
                b.setGravity(Gravity.CENTER);
                b.setOnClickListener(v -> {
                    Intent i = new Intent(this, PlaybackService.class)
                            .setAction(PlaybackService.ACTION_DEVICE);
                    i.putExtra("name", name);
                    if (Build.VERSION.SDK_INT >= 26) {
                        try { startForegroundService(i); }
                        catch (Exception e) { startService(i); }
                    } else startService(i);
                    statusTv.setText("Forzando: " + name);
                    lastDeviceSig = "";
                    handler.postDelayed(this::refreshPlayer, 600);
                });
                deviceBox.addView(b);
            }
        } catch (Exception ignored) {}
    }

    @Override public void onBackPressed() {
        if (currentShow != null) showShows();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        io.shutdownNow();
        super.onDestroy();
    }
}
