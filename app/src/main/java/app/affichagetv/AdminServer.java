package app.affichagetv;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Admin web sur le réseau local (http://ip-de-la-TV:8080), protégée par le mot de passe admin (utilisateur « admin »).
 * Sans mot de passe défini sur la TV, elle répond seulement que l'admin est coupée.
 */
final class AdminServer {

    private static final String USER = "admin";
    private static final int MAX_BODY = 256 * 1024;
    /** Envoi de page (HTML ou image) : jusqu'à 20 Mo. */
    private static final int MAX_UPLOAD = 20 * 1024 * 1024;

    private final Context context;
    private final int port;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private volatile ServerSocket server;
    private volatile boolean running;

    AdminServer(Context context, int port) {
        this.context = context.getApplicationContext();
        this.port = port;
    }

    void start() {
        running = true;
        Thread t = new Thread(this::acceptLoop, "admin-http");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
            // Déjà fermé.
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        try (ServerSocket s = new ServerSocket(port)) {
            server = s;
            Log.i(PlayerService.TAG, "admin web sur le port " + port);
            while (running) {
                Socket client = s.accept();
                pool.execute(() -> handle(client));
            }
        } catch (Exception e) {
            if (running) Log.w(PlayerService.TAG, "admin web arrêtée : " + e);
        }
    }

    private void handle(Socket client) {
        try (Socket c = client) {
            c.setSoTimeout(10_000);
            InputStream in = new BufferedInputStream(c.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            Map<String, String> headers = new HashMap<>();
            for (String line; (line = readLine(in)) != null && !line.isEmpty(); ) {
                int colon = line.indexOf(':');
                if (colon > 0) headers.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
            }
            String[] parts = requestLine.split(" ");
            String method = parts[0];
            String target = parts.length > 1 ? parts[1] : "/";
            String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
            String query = target.contains("?") ? target.substring(target.indexOf('?') + 1) : "";
            int length = 0;
            try {
                length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            } catch (NumberFormatException ignored) {
                // Pas de corps.
            }
            if (length > (path.equals("/api/pages") ? MAX_UPLOAD : MAX_BODY)) {
                send(c.getOutputStream(), 413, "text/plain", "Trop gros");
                return;
            }
            byte[] body = new byte[length];
            int read = 0;
            while (read < length) {
                int n = in.read(body, read, length - read);
                if (n < 0) break;
                read += n;
            }
            byte[] raw = read == length ? body : java.util.Arrays.copyOf(body, read);
            route(c.getOutputStream(), method, path, query, headers, new String(raw, StandardCharsets.UTF_8), raw);
        } catch (Exception e) {
            Log.w(PlayerService.TAG, "requête admin : " + e);
        }
    }

    private void route(OutputStream out, String method, String path, String query, Map<String, String> headers,
                       String body, byte[] raw) throws Exception {
        Config cfg = Config.load(context);
        if (cfg.adminPassword.isEmpty()) {
            send(out, 403, "text/html; charset=utf-8", "<h1>Admin coupée</h1><p>Définissez un mot de passe admin "
                    + "dans les réglages de la TV (Affichage – Réglages → Sécurité).</p>");
            return;
        }
        if (!authorized(headers.get("authorization"), cfg.adminPassword)) {
            String msg = "Authentification requise";
            byte[] b = msg.getBytes(StandardCharsets.UTF_8);
            out.write(("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"Affichage TV\", charset=\"UTF-8\"\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(b);
            return;
        }
        // Fichiers des pages, pour les aperçus : envoyées (/pages/…) et intégrées (/builtin/…).
        if (method.equals("GET") && path.startsWith("/pages/")) {
            String name = path.substring(7);
            java.io.File f = name.equals(Pages.LOGO) ? new java.io.File(Pages.dir(context), Pages.LOGO) : Pages.uploaded(context, name);
            if (f == null || !f.exists()) send(out, 404, "text/plain; charset=utf-8", "Introuvable");
            else sendBytes(out, mime(name), java.nio.file.Files.readAllBytes(f.toPath()));
            return;
        }
        if (method.equals("GET") && path.startsWith("/builtin/")) {
            String name = path.substring(9);
            boolean known = name.equals(Pages.LOGO);
            for (Pages.Info p : Pages.list(context)) if (p.builtin && p.file.equals(name)) known = true;
            if (!known) send(out, 404, "text/plain; charset=utf-8", "Introuvable");
            else sendBytes(out, mime(name), assetBytes(name));
            return;
        }
        PlayerService s = PlayerService.get();
        switch (method + " " + path) {
            case "GET /":
                send(out, 200, "text/html; charset=utf-8", asset("admin.html"));
                return;
            case "GET /logo.jpg":
                sendBytes(out, "image/jpeg", assetBytes("logo.jpg"));
                return;
            case "GET /api/config": {
                JSONObject o = cfg.toJson();
                o.put("pin", "");
                o.put("adminPassword", "");
                o.put("hasPin", !cfg.pin.isEmpty());
                send(out, 200, "application/json", o.toString());
                return;
            }
            case "POST /api/config": {
                JSONObject in = new JSONObject(body);
                // Champs secrets : absents ou vides = on garde l'existant ; « clearPin » retire le PIN.
                if (in.optString("adminPassword", "").isEmpty()) in.put("adminPassword", cfg.adminPassword);
                if (in.optBoolean("clearPin", false)) in.put("pin", "");
                else if (in.optString("pin", "").isEmpty()) in.put("pin", cfg.pin);
                // Tuiles retirées : gérées par /api/pages, jamais par une page d'admin restée ouverte.
                in.put("hiddenPages", new JSONArray(cfg.hiddenPages));
                // Nom de l'écran : même chose, il a sa propre commande (/api/name).
                in.put("screenName", cfg.screenName);
                Config.fromJson(in).save(context);
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            }
            case "POST /api/name": {
                cfg.screenName = Config.cleanName(param(query, "value"));
                cfg.save(context);
                send(out, 200, "application/json", new JSONObject().put("ok", true).put("screenName", cfg.screenName).toString());
                return;
            }
            case "GET /api/pages": {
                JSONArray arr = new JSONArray();
                for (Pages.Info p : Pages.list(context)) {
                    arr.put(new JSONObject().put("address", p.address).put("file", p.file).put("builtin", p.builtin)
                            .put("image", p.image).put("size", p.size)
                            .put("url", (p.builtin ? "builtin/" : "pages/") + p.file));
                }
                send(out, 200, "application/json", arr.toString());
                return;
            }
            case "POST /api/pages": {
                String name = param(query, "name");
                if (!Pages.validName(name) || Pages.LOGO.equals(name)) {
                    send(out, 400, "application/json", "{\"ok\":false,\"error\":\"Nom refusé : lettres, chiffres, . _ - et extension .html .jpg .png .webp .gif\"}");
                    return;
                }
                if (raw.length == 0) {
                    send(out, 400, "application/json", "{\"ok\":false,\"error\":\"Fichier vide\"}");
                    return;
                }
                if (!Pages.fits(context, name, raw.length)) {
                    send(out, 507, "application/json", new JSONObject().put("ok", false).put("error",
                            "Stockage plein : la limite des pages (marge système comprise) serait dépassée. Supprimez des pages.").toString());
                    return;
                }
                Pages.save(context, name, raw);
                send(out, 200, "application/json", new JSONObject().put("ok", true).put("address", Pages.UPLOAD_PREFIX + name).toString());
                return;
            }
            case "DELETE /api/pages": {
                String address = param(query, "address");
                boolean ok = Pages.delete(context, address != null ? address : param(query, "name"));
                send(out, ok ? 200 : 404, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            case "POST /api/pages/restore": {
                boolean ok = Pages.restore(context, param(query, "address"));
                send(out, ok ? 200 : 404, "application/json", "{\"ok\":" + ok + "}");
                return;
            }
            case "GET /api/storage": {
                Pages.Storage st = Pages.storage(context);
                send(out, 200, "application/json", new JSONObject().put("used", st.used).put("limit", st.limit)
                        .put("remaining", st.remaining()).put("total", st.total).put("free", st.free)
                        .put("reserve", st.reserve).put("quota", Pages.QUOTA).toString());
                return;
            }
            case "GET /api/status": {
                JSONObject st = s == null ? new JSONObject().put("state", "arrêté") : s.status();
                try {
                    android.content.pm.PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                    st.put("version", pi.versionName).put("versionCode", pi.getLongVersionCode());
                } catch (Exception ignored) {
                    // Version inconnue : la page affiche « v… ».
                }
                st.put("screenName", cfg.screenName);
                // Serveur de pilotage de l'alimentation : dernier passage et dernier ordre exécuté.
                long seen = PowerReport.seenAt(context);
                st.put("powerSeenSecondsAgo", seen == 0 ? -1 : (System.currentTimeMillis() - seen) / 1000);
                st.put("powerLast", PowerReport.last(context));
                send(out, 200, "application/json", st.toString());
                return;
            }
            case "GET /api/sources": {
                JSONArray inputs = new JSONArray();
                for (Sources.Choice ch : Sources.inputs(context)) inputs.put(new JSONObject().put("value", ch.value).put("label", ch.label));
                JSONArray apps = new JSONArray();
                for (Sources.Choice ch : Sources.apps(context)) apps.put(new JSONObject().put("value", ch.value).put("label", ch.label));
                send(out, 200, "application/json", new JSONObject().put("inputs", inputs).put("apps", apps).toString());
                return;
            }
            case "POST /api/power": {
                // Ordre manuel : le serveur de pilotage l'exécute à son prochain passage (moins d'une minute).
                String action = param(query, "action");
                if (!"on".equals(action) && !"off".equals(action)) {
                    send(out, 400, "application/json", "{\"ok\":false}");
                    return;
                }
                Config pc = Config.load(context);
                pc.powerRequestId = System.currentTimeMillis();
                pc.powerRequestAction = action;
                pc.save(context);
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            }
            case "POST /api/next":
                if (s != null) s.next();
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            case "POST /api/resume":
                if (s != null) s.resume();
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            case "POST /api/pause":
                if (s != null) s.pause(intParam(query, "minutes", 30));
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            case "POST /api/show":
                if (s != null) s.show(intParam(query, "index", 0));
                send(out, 200, "application/json", "{\"ok\":true}");
                return;
            default:
                send(out, 404, "text/plain; charset=utf-8", "Introuvable");
        }
    }

    private static boolean authorized(String header, String password) {
        if (header == null || !header.startsWith("Basic ")) return false;
        try {
            String decoded = new String(Base64.decode(header.substring(6).trim(), Base64.DEFAULT), StandardCharsets.UTF_8);
            return decoded.equals(USER + ":" + password);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String param(String query, String name) {
        for (String kv : query.split("&")) {
            String[] p = kv.split("=", 2);
            if (p.length == 2 && p[0].equals(name)) {
                try {
                    return java.net.URLDecoder.decode(p[1], "UTF-8");
                } catch (Exception e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String mime(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html; charset=utf-8";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private static int intParam(String query, String name, int fallback) {
        for (String kv : query.split("&")) {
            String[] p = kv.split("=", 2);
            if (p.length == 2 && p[0].equals(name)) {
                try {
                    return Integer.parseInt(p[1]);
                } catch (NumberFormatException e) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private String asset(String name) throws Exception {
        return new String(assetBytes(name), StandardCharsets.UTF_8);
    }

    private byte[] assetBytes(String name) throws Exception {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
            return buf.toByteArray();
        }
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) break;
        }
        if (c == -1 && buf.size() == 0) return null;
        return buf.toString(StandardCharsets.UTF_8.name());
    }

    private static void send(OutputStream out, int code, String type, String text) throws Exception {
        sendRaw(out, code, type, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(OutputStream out, String type, byte[] data) throws Exception {
        sendRaw(out, 200, type, data);
    }

    private static void sendRaw(OutputStream out, int code, String type, byte[] data) throws Exception {
        String reason = code == 200 ? "OK" : code == 400 ? "Bad Request" : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : code == 507 ? "Insufficient Storage" : "Error";
        out.write(("HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + data.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.flush();
    }
}
