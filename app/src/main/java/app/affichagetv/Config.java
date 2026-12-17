package app.affichagetv;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Réglages de l'affichage, enregistrés en JSON dans files/config.json. Même format pour la TV et l'admin web. */
final class Config {

    static final String TYPE_WEB = "web";
    static final String TYPE_INPUT = "input";
    static final String TYPE_APP = "app";

    static final String OUTSIDE_BLACK = "black";
    static final String OUTSIDE_STOP = "stop";
    static final String OUTSIDE_ITEM = "item";

    /** Une source de la playlist. */
    static final class Item {
        String type = TYPE_WEB;
        String label = "";
        String value = "";
        int minutes = 15;
        boolean enabled = true;
        /** Pour une source web avec plusieurs pages (« page1 | page2 ») : secondes avant de passer à la suivante. */
        int rotateSeconds = 40;

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("type", type).put("label", label).put("value", value)
                    .put("minutes", minutes).put("enabled", enabled).put("rotateSeconds", rotateSeconds);
        }

        /** Les pages d'une source web, séparées par « | ». */
        List<String> pages() {
            List<String> out = new ArrayList<>();
            for (String p : value.split("\\|")) if (!p.trim().isEmpty()) out.add(p.trim());
            return out;
        }

        static Item fromJson(JSONObject o) {
            Item i = new Item();
            i.type = o.optString("type", TYPE_WEB);
            i.label = o.optString("label", "");
            i.value = o.optString("value", "");
            i.minutes = Math.max(1, o.optInt("minutes", 15));
            i.enabled = o.optBoolean("enabled", true);
            i.rotateSeconds = clamp(o.optInt("rotateSeconds", 40), 5, 3600);
            return i;
        }

        String title() {
            if (!label.isEmpty()) return label;
            return value;
        }
    }

    /** Nom de l'écran, pour distinguer les TV (« Écran du bureau », « Atelier »…) ; vide = pas encore nommé. */
    String screenName = "";
    static final String UNNAMED = "Écran sans nom";

    boolean enabled = true;
    final List<Item> items = new ArrayList<>();

    /** Dates de diffusion par page : adresse → {du, au, chaque année}, inclus, « AAAA-MM-JJ » ; vide = sans limite.
     *  « chaque année » ("1") : seuls le jour et le mois comptent, la période revient tous les ans (anniversaires). */
    final Map<String, String[]> pageDates = new LinkedHashMap<>();

    /** Tuiles intégrées retirées de la bibliothèque (« about:nom ») : elles font partie de l'appli, on les masque. */
    final java.util.Set<String> hiddenPages = new java.util.LinkedHashSet<>();

    // Allumage / extinction de la TV : appliqués par un serveur de pilotage facultatif (dossier serveur/), qui lit ces réglages
    // chaque minute par ADB. L'appli seule ne peut pas mettre la TV en veille ni la rallumer.
    boolean powerEnabled = true;
    String powerDays = "12345";
    String powerOn = "07:00";
    String powerOff = "19:00";
    /** Ordre manuel (« on » / « off ») depuis l'admin web ; l'identifiant évite de l'exécuter deux fois. */
    long powerRequestId = 0;
    String powerRequestAction = "";

    boolean scheduleEnabled = false;
    String days = "12345";           // 1 = lundi … 7 = dimanche
    String start = "08:00";
    String end = "18:00";
    String outside = OUTSIDE_STOP;
    int outsideItem = 0;

    String pin = "";
    String adminPassword = "";
    int adminPort = 8080;
    int pauseMinutes = 5;
    int reloadMinutes = 0;
    int webZoom = 100;
    int bootDelaySeconds = 5;
    String tvApp = "";

    /** Nom à afficher, jamais vide. */
    String displayName() {
        return screenName.isEmpty() ? UNNAMED : screenName;
    }

    /** Nom nettoyé : une seule ligne, 60 caractères au plus. */
    static String cleanName(String s) {
        String n = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        return n.length() > 60 ? n.substring(0, 60).trim() : n;
    }

    // --- Lecture / écriture ---

    private static final Object LOCK = new Object();
    private static final List<Runnable> listeners = new ArrayList<>();

    static void addListener(Runnable r) {
        synchronized (listeners) { listeners.add(r); }
    }

    static void removeListener(Runnable r) {
        synchronized (listeners) { listeners.remove(r); }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "config.json");
    }

    static Config load(Context c) {
        synchronized (LOCK) {
            File f = file(c);
            if (!f.exists()) return defaults();
            try {
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                return fromJson(new JSONObject(s));
            } catch (Exception e) {
                return defaults();
            }
        }
    }

    void save(Context c) {
        synchronized (LOCK) {
            File f = file(c);
            File tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(toJson().toString(2).getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                return;
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(f);
        }
        List<Runnable> copy;
        synchronized (listeners) { copy = new ArrayList<>(listeners); }
        for (Runnable r : copy) r.run();
    }

    /** Premier démarrage : la page d'horloge intégrée. */
    static Config defaults() {
        Config c = new Config();
        Item web = new Item();
        web.label = "Pages";
        web.value = PlayerActivity.BUILTIN;
        c.items.add(web);
        return c;
    }

    JSONObject toJson() throws JSONException {
        JSONArray arr = new JSONArray();
        for (Item i : items) arr.put(i.toJson());
        JSONObject dates = new JSONObject();
        for (Map.Entry<String, String[]> e : pageDates.entrySet())
            dates.put(e.getKey(), new JSONObject().put("from", e.getValue()[0]).put("until", e.getValue()[1])
                    .put("yearly", "1".equals(e.getValue()[2])));
        return new JSONObject()
                .put("screenName", screenName)
                .put("enabled", enabled)
                .put("items", arr)
                .put("pageDates", dates)
                .put("hiddenPages", new JSONArray(hiddenPages))
                .put("power", new JSONObject()
                        .put("enabled", powerEnabled).put("days", powerDays)
                        .put("on", powerOn).put("off", powerOff)
                        .put("request", new JSONObject().put("id", powerRequestId).put("action", powerRequestAction)))
                .put("schedule", new JSONObject()
                        .put("enabled", scheduleEnabled).put("days", days)
                        .put("start", start).put("end", end)
                        .put("outside", outside).put("outsideItem", outsideItem))
                .put("pin", pin)
                .put("adminPassword", adminPassword)
                .put("adminPort", adminPort)
                .put("pauseMinutes", pauseMinutes)
                .put("reloadMinutes", reloadMinutes)
                .put("webZoom", webZoom)
                .put("bootDelaySeconds", bootDelaySeconds)
                .put("tvApp", tvApp);
    }

    static Config fromJson(JSONObject o) {
        Config c = new Config();
        c.screenName = cleanName(o.optString("screenName", ""));
        c.enabled = o.optBoolean("enabled", true);
        JSONArray arr = o.optJSONArray("items");
        if (arr != null) {
            for (int k = 0; k < arr.length(); k++) {
                JSONObject it = arr.optJSONObject(k);
                if (it != null) c.items.add(Item.fromJson(it));
            }
        }
        JSONArray hp = o.optJSONArray("hiddenPages");
        if (hp != null) for (int k = 0; k < hp.length(); k++) if (!hp.optString(k).isEmpty()) c.hiddenPages.add(hp.optString(k));
        JSONObject pw = o.optJSONObject("power");
        if (pw != null) {
            c.powerEnabled = pw.optBoolean("enabled", true);
            c.powerDays = pw.optString("days", "12345");
            c.powerOn = validTime(pw.optString("on", "07:00"), "07:00");
            c.powerOff = validTime(pw.optString("off", "19:00"), "19:00");
            JSONObject rq = pw.optJSONObject("request");
            if (rq != null) {
                c.powerRequestId = rq.optLong("id", 0);
                c.powerRequestAction = rq.optString("action", "");
            }
        }
        JSONObject pd = o.optJSONObject("pageDates");
        if (pd != null) {
            for (java.util.Iterator<String> k = pd.keys(); k.hasNext(); ) {
                String addr = k.next();
                JSONObject d = pd.optJSONObject(addr);
                if (d == null) continue;
                String from = validDate(d.optString("from", "")), until = validDate(d.optString("until", ""));
                String yearly = d.optBoolean("yearly", false) ? "1" : "";
                if (!from.isEmpty() || !until.isEmpty()) c.pageDates.put(addr, new String[]{from, until, yearly});
            }
        }
        JSONObject s = o.optJSONObject("schedule");
        if (s != null) {
            c.scheduleEnabled = s.optBoolean("enabled", false);
            c.days = s.optString("days", "12345");
            c.start = validTime(s.optString("start", "08:00"), "08:00");
            c.end = validTime(s.optString("end", "18:00"), "18:00");
            c.outside = s.optString("outside", OUTSIDE_STOP);
            c.outsideItem = s.optInt("outsideItem", 0);
        }
        c.pin = o.optString("pin", "");
        c.adminPassword = o.optString("adminPassword", "");
        c.adminPort = clamp(o.optInt("adminPort", 8080), 1024, 65535);
        c.pauseMinutes = clamp(o.optInt("pauseMinutes", 5), 0, 240);
        c.reloadMinutes = clamp(o.optInt("reloadMinutes", 0), 0, 1440);
        c.webZoom = clamp(o.optInt("webZoom", 100), 25, 400);
        c.bootDelaySeconds = clamp(o.optInt("bootDelaySeconds", 5), 0, 600);
        c.tvApp = o.optString("tvApp", "");
        return c;
    }

    Config copy() {
        try {
            return fromJson(toJson());
        } catch (JSONException e) {
            return defaults();
        }
    }

    // --- Plages horaires ---

    /** Vrai si l'alternance doit tourner maintenant (toujours vrai sans plage horaire). */
    boolean inSchedule(Calendar now) {
        if (!scheduleEnabled) return true;
        int dow = now.get(Calendar.DAY_OF_WEEK);           // dimanche = 1
        int day = dow == Calendar.SUNDAY ? 7 : dow - 1;    // lundi = 1
        if (days.indexOf((char) ('0' + day)) < 0) return false;
        int minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int a = minutes(start), b = minutes(end);
        if (a == b) return true;
        return a < b ? minute >= a && minute < b : minute >= a || minute < b;
    }

    static int minutes(String hhmm) {
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }

    static String validTime(String s, String fallback) {
        if (s == null || !s.matches("([01]?\\d|2[0-3]):[0-5]\\d")) return fallback;
        String[] p = s.split(":");
        return String.format("%02d:%s", Integer.parseInt(p[0]), p[1]);
    }

    // --- Dates de diffusion des pages ---

    static String today(Calendar now) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d", now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH));
    }

    static String validDate(String s) {
        return s != null && s.matches("\\d{4}-\\d{2}-\\d{2}") ? s : "";
    }

    /** Vrai si la page est dans sa période de diffusion aujourd'hui (toujours vrai sans dates). */
    boolean pageLive(String address, Calendar now) {
        String[] d = pageDates.get(address);
        if (d == null) return true;
        String t = today(now);
        if (d.length > 2 && "1".equals(d[2])) {
            // Chaque année : on compare « MM-JJ » ; une période à cheval sur le Nouvel An (du 20/12 au 05/01) boucle.
            String md = t.substring(5), f = d[0].isEmpty() ? "" : d[0].substring(5), u = d[1].isEmpty() ? "" : d[1].substring(5);
            if (!f.isEmpty() && !u.isEmpty() && f.compareTo(u) > 0) return md.compareTo(f) >= 0 || md.compareTo(u) <= 0;
            return (f.isEmpty() || md.compareTo(f) >= 0) && (u.isEmpty() || md.compareTo(u) <= 0);
        }
        return (d[0].isEmpty() || t.compareTo(d[0]) >= 0) && (d[1].isEmpty() || t.compareTo(d[1]) <= 0);
    }

    /** La source web qui reçoit les tuiles : la première qui en contient déjà (ou vide) ; null s'il n'y en a pas
     *  (une source web réservée à un site n'est pas concernée). */
    Item tileSource() {
        for (Item it : items) {
            if (!TYPE_WEB.equals(it.type)) continue;
            if (it.pages().isEmpty()) return it;
            for (String p : it.pages()) if (Pages.isTile(p)) return it;
        }
        return null;
    }

    /** Ajoute ou retire une tuile de l'affichage. */
    void toggleTile(String address) {
        Item it = tileSource();
        if (it == null) {
            it = new Item();
            it.label = "Pages";
            items.add(it);
        }
        List<String> p = it.pages();
        if (!p.remove(address)) {
            if (p.isEmpty()) it.enabled = true;
            p.add(address);
        } else if (p.isEmpty()) it.enabled = false;   // plus rien à montrer
        it.value = String.join(" | ", p);
    }

    /** Oublie une tuile supprimée : dates de diffusion et sources qui l'utilisaient. Une source vidée est désactivée. */
    void forgetPage(String address) {
        pageDates.remove(address);
        for (Item it : items) {
            if (!TYPE_WEB.equals(it.type)) continue;
            List<String> p = it.pages();
            if (!p.removeIf(address::equals)) continue;
            it.value = String.join(" | ", p);
            if (p.isEmpty()) it.enabled = false;
        }
    }

    /** Les pages d'une source web à diffuser aujourd'hui. */
    List<String> livePages(Item it, Calendar now) {
        List<String> out = new ArrayList<>();
        for (String p : it.pages()) if (pageLive(p, now)) out.add(p);
        return out;
    }

    /** Sources à faire tourner maintenant : activées, et pour une source web, au moins une page dans ses dates. */
    List<Integer> activeIndexes() {
        Calendar now = Calendar.getInstance();
        List<Integer> out = new ArrayList<>();
        for (int k = 0; k < items.size(); k++) {
            Item it = items.get(k);
            if (!it.enabled) continue;
            if (TYPE_WEB.equals(it.type) && !it.pages().isEmpty() && livePages(it, now).isEmpty()) continue;
            out.add(k);
        }
        return out;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
