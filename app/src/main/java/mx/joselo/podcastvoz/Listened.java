package mx.joselo.podcastvoz;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Episodios ya escuchados/descartados. Persiste entre sesiones.
 *  Clave = URL del enclosure (estable en los feeds RSS). */
public class Listened {
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("listened", Context.MODE_PRIVATE);
    }
    public static boolean is(Context c, String url) {
        if (url == null || url.isEmpty()) return false;
        return prefs(c).getBoolean("u_" + url, false);
    }
    public static void mark(Context c, String url) {
        if (url == null || url.isEmpty()) return;
        prefs(c).edit().putBoolean("u_" + url, true).apply();
        // al descartar, limpia la posicion guardada
        c.getSharedPreferences("pos", Context.MODE_PRIVATE).edit()
                .remove("p_" + url.hashCode()).apply();
    }
    public static void unmark(Context c, String url) {
        if (url == null || url.isEmpty()) return;
        prefs(c).edit().remove("u_" + url).apply();
    }
    public static int count(Context c) {
        int n = 0;
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("u_")) n++;
        return n;
    }
}
