package app.affichagetv;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Les pages affichables : celles intégrées à l'appli (assets, « about:nom ») et celles envoyées depuis l'admin
 * web, rangées dans files/pages de l'appli (« page:nom.html » ou « page:affiche.jpg »).
 */
final class Pages {

    static final String BUILTIN_PREFIX = "about:";
    static final String UPLOAD_PREFIX = "page:";
    /** Image partagée par les pages : copiée à côté des pages envoyées pour qu'elles puissent l'utiliser. */
    static final String LOGO = "logo.jpg";
    private static final List<String> NOT_PAGES = Arrays.asList("admin.html");

    /** Une page de la bibliothèque. */
    static final class Info {
        final String address;   // about:nom ou page:fichier
        final String file;      // nom de fichier
        final boolean builtin;
        final boolean image;
        final long size;

        Info(String address, String file, boolean builtin, boolean image, long size) {
            this.address = address;
            this.file = file;
            this.builtin = builtin;
            this.image = image;
            this.size = size;
        }
    }

    private Pages() {}

    // --- Stockage : jauge et limite des pages envoyées ---

    /** Plafond des pages envoyées, quelle que soit la place libre. */
    static final long QUOTA = 2L * 1024 * 1024 * 1024;
    /** Réserve laissée au système de la TV (mises à jour, cache, applis) : le plus grand des deux. */
    static final long RESERVE_MIN = 1536L * 1024 * 1024;
    static final int RESERVE_PERCENT = 20;

    /** État du stockage, en octets. */
    static final class Storage {
        long used;      // pages envoyées
        long limit;     // ce que les pages peuvent occuper au total (marge comprise)
        long total;     // stockage interne de la TV
        long free;      // libre sur la TV
        long reserve;   // réservé au système

        long remaining() { return Math.max(0, limit - used); }
    }

    static long usedBytes(Context c) {
        long n = 0;
        File[] files = dir(c).listFiles();
        if (files != null) for (File f : files) if (f.isFile()) n += f.length();
        return n;
    }

    static Storage storage(Context c) {
        Storage s = new Storage();
        android.os.StatFs st = new android.os.StatFs(c.getFilesDir().getPath());
        s.total = st.getTotalBytes();
        s.free = st.getAvailableBytes();
        s.reserve = Math.max(RESERVE_MIN, s.total * RESERVE_PERCENT / 100);
        s.used = usedBytes(c);
        s.limit = Math.min(QUOTA, s.used + Math.max(0, s.free - s.reserve));
        return s;
    }

    /** Vrai si envoyer « size » octets sous ce nom tient dans la limite (un fichier remplacé libère sa place). */
    static boolean fits(Context c, String name, long size) {
        File old = uploaded(c, name);
        long freed = old != null && old.exists() ? old.length() : 0;
        Storage s = storage(c);
        return size - freed <= s.remaining();
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "pages");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        File logo = new File(d, LOGO);
        if (!logo.exists()) {
            try (InputStream in = c.getAssets().open(LOGO); OutputStream out = new FileOutputStream(logo)) {
                copy(in, out);
            } catch (Exception ignored) {
                // Sans logo, les pages s'affichent quand même.
            }
        }
        return d;
    }

    /** Nom de fichier accepté : lettres, chiffres, . _ -, avec une extension de page ou d'image. */
    static boolean validName(String name) {
        if (name == null || name.length() > 80 || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]*") || name.contains("..")) {
            return false;
        }
        return isHtml(name) || isImage(name);
    }

    static boolean isHtml(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".html") || n.endsWith(".htm");
    }

    static boolean isImage(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".gif");
    }

    /** La bibliothèque : tuiles intégrées (sauf celles retirées), puis tuiles envoyées. */
    static List<Info> list(Context c) {
        List<Info> out = new ArrayList<>();
        java.util.Set<String> hidden = Config.load(c).hiddenPages;
        try {
            String[] assets = c.getAssets().list("");
            if (assets != null) {
                Arrays.sort(assets);
                for (String a : assets) {
                    if (!a.endsWith(".html") || NOT_PAGES.contains(a)) continue;
                    String base = a.substring(0, a.length() - 5);
                    if (hidden.contains(BUILTIN_PREFIX + base)) continue;
                    out.add(new Info(BUILTIN_PREFIX + base, a, true, false, 0));
                }
            }
        } catch (Exception ignored) {
            // Pas d'assets lisibles : seulement les pages envoyées.
        }
        File[] files = dir(c).listFiles();
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                String n = f.getName();
                if (n.equals(LOGO) || !validName(n)) continue;
                out.add(new Info(UPLOAD_PREFIX + n, n, false, isImage(n), f.length()));
            }
        }
        return out;
    }

    static File uploaded(Context c, String name) {
        return validName(name) ? new File(dir(c), name) : null;
    }

    static void save(Context c, String name, byte[] data) throws Exception {
        File f = uploaded(c, name);
        if (f == null) throw new IllegalArgumentException("nom de fichier refusé");
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(f)) throw new IllegalStateException("enregistrement impossible");
    }

    /** Vrai pour une tuile de la bibliothèque (intégrée ou envoyée), faux pour une adresse de site. */
    static boolean isTile(String address) {
        return address.startsWith(UPLOAD_PREFIX) || (address.startsWith(BUILTIN_PREFIX) && !address.equals("about:blank"));
    }

    /**
     * Supprime une tuile et la retire des sources qui l'utilisaient. Envoyée : le fichier est effacé. Intégrée à
     * l'appli : elle est masquée, et peut être remise (restore).
     */
    static boolean delete(Context c, String address) {
        Config cfg = Config.load(c);
        if (address != null && address.startsWith(BUILTIN_PREFIX)) {
            boolean known = false;
            for (Info p : list(c)) known |= p.address.equals(address);
            if (!known) return false;
            cfg.hiddenPages.add(address);
        } else {
            // Ancienne forme acceptée : le nom de fichier seul (scripts du serveur).
            if (address != null && address.startsWith(UPLOAD_PREFIX)) address = address.substring(UPLOAD_PREFIX.length());
            File f = uploaded(c, address);
            if (f == null || LOGO.equals(address) || !f.exists() || !f.delete()) return false;
            address = UPLOAD_PREFIX + address;
        }
        cfg.forgetPage(address);
        cfg.save(c);
        return true;
    }

    /** Remet une tuile intégrée dans la bibliothèque (non cochée). */
    static boolean restore(Context c, String address) {
        Config cfg = Config.load(c);
        if (!cfg.hiddenPages.remove(address)) return false;
        cfg.save(c);
        return true;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
    }
}
