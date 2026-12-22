package mx.joselo.podcastvoz;

import android.graphics.Color;

public class Shows {
    public static class Show {
        public final String name, feed, filter, artwork, tagline;
        public final int accent;
        public Show(String n, String f, String filter, String artwork, String tagline, int accent) {
            name = n; feed = f; this.filter = filter;
            this.artwork = artwork; this.tagline = tagline; this.accent = accent;
        }
    }
    // Feeds y portadas verificados 22-dic-2026 via iTunes Search API + RSS real.
    // Los Resolvedores no tiene feed propio: vive dentro de Se Me Subió el Muerto
    // (misma portada de origen, tarjeta y acento propios).
    public static final Show[] ALL = {
        new Show("LOS RESOLVEDORES",
            "https://anchor.fm/s/2c3d6c98/podcast/rss", "resolvedores",
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/47/14/c8/4714c8ad-2a44-812c-2b94-b78fc34a47b3/mza_5867930077634688985.jpg/600x600bb.jpg",
            "Tus episodios favoritos, directo", Color.rgb(0, 230, 118)),
        new Show("SE ME SUBIÓ EL MUERTO",
            "https://anchor.fm/s/2c3d6c98/podcast/rss", null,
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts211/v4/47/14/c8/4714c8ad-2a44-812c-2b94-b78fc34a47b3/mza_5867930077634688985.jpg/600x600bb.jpg",
            "Historias que erizan la piel", Color.rgb(255, 82, 82)),
        new Show("HERMANOS DE LECHE",
            "https://www.spreaker.com/show/5337194/episodes/feed", null,
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/06/50/66/06506682-37ff-b979-3e92-a03fd3db94c5/mza_13729856809972851663.jpg/600x600bb.jpg",
            "Comedia entre hermanos", Color.rgb(64, 196, 255)),
        new Show("LA COTORRISA",
            "https://feeds.simplecast.com/xE9e0As4", null,
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/60/ec/9a/60ec9a66-b29d-ab08-f257-be1a69ba4cc5/mza_14695168599780731050.jpeg/600x600bb.jpg",
            "Anécdotas y desmadre", Color.rgb(255, 213, 79)),
        new Show("LOS CACHIRULES",
            "https://anchor.fm/s/d5ce612c/podcast/rss", null,
            "https://is1-ssl.mzstatic.com/image/thumb/Podcasts221/v4/77/06/e8/7706e8fa-8ee8-50ed-6db5-c3e509b25bed/mza_8438976383882965025.jpg/600x600bb.jpg",
            "Risas pa' el camino", Color.rgb(186, 104, 255)),
    };

    public static Show byName(String name) {
        if (name == null) return null;
        for (Show s : ALL) if (s.name.equals(name)) return s;
        return null;
    }
}
