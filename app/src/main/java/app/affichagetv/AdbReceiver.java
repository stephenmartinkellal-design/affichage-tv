package app.affichagetv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONObject;

/**
 * Pilotage depuis un ordinateur par ADB (réservé au shell : permission DUMP dans le manifeste).
 *   adb shell am broadcast -a app.affichagetv.SET_CONFIG --es json '{...}' -n app.affichagetv/.AdbReceiver
 *   adb shell am broadcast -a app.affichagetv.NEXT -n app.affichagetv/.AdbReceiver   (PAUSE --ei minutes 30, RESUME, SHOW --ei index 0)
 * Pour SET_CONFIG, un mot de passe admin ou un PIN absents gardent leur valeur.
 */
public class AdbReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction() == null ? "" : intent.getAction();
        PlayerService.start(context, false);
        PlayerService s = PlayerService.get();
        try {
            switch (action) {
                case "app.affichagetv.SET_CONFIG": {
                    Config old = Config.load(context);
                    JSONObject in = new JSONObject(intent.getStringExtra("json"));
                    // Secrets : absents ou masqués (« *** », tels que GET_CONFIG les renvoie) = on garde l'existant.
                    // Sans ça, renvoyer la config lue par GET_CONFIG remplaçait PIN et mot de passe par « *** ».
                    if (!in.has("adminPassword") || "***".equals(in.optString("adminPassword"))) in.put("adminPassword", old.adminPassword);
                    if (!in.has("pin") || "***".equals(in.optString("pin"))) in.put("pin", old.pin);
                    if (!in.has("screenName")) in.put("screenName", old.screenName);
                    if (!in.has("hiddenPages")) in.put("hiddenPages", new org.json.JSONArray(old.hiddenPages));
                    Config.fromJson(in).save(context);
                    setResultData("ok");
                    break;
                }
                case "app.affichagetv.GET_CONFIG": {
                    JSONObject o = Config.load(context).toJson();
                    o.put("adminPassword", o.optString("adminPassword").isEmpty() ? "" : "***");
                    o.put("pin", o.optString("pin").isEmpty() ? "" : "***");
                    setResultData(o.toString());
                    break;
                }
                case "app.affichagetv.POWER_REPORT":
                    // Serveur de pilotage : « je suis passé » (+ ce qui a été fait, s'il y a lieu).
                    PowerReport.seen(context, intent.getStringExtra("msg"));
                    setResultData("ok");
                    break;
                case "app.affichagetv.NEXT":
                    if (s != null) s.next();
                    break;
                case "app.affichagetv.PAUSE":
                    if (s != null) s.pause(intent.getIntExtra("minutes", 30));
                    break;
                case "app.affichagetv.RESUME":
                    if (s != null) s.resume();
                    break;
                case "app.affichagetv.SHOW":
                    if (s != null) s.show(intent.getIntExtra("index", 0));
                    break;
                case "app.affichagetv.PUT_PAGE": {
                    // adb push page.html /data/local/tmp/page.html ; chmod 644 ; puis --es path … --es name page.html
                    String name = intent.getStringExtra("name");
                    java.io.File src = new java.io.File(intent.getStringExtra("path"));
                    if (!Pages.fits(context, name, src.length())) {
                        setResultData("refusé : stockage plein (limite des pages, marge système comprise)");
                        break;
                    }
                    Pages.save(context, name, java.nio.file.Files.readAllBytes(src.toPath()));
                    setResultData("ok : " + Pages.UPLOAD_PREFIX + name);
                    break;
                }
                case "app.affichagetv.STORAGE": {
                    Pages.Storage st = Pages.storage(context);
                    setResultData(String.format(java.util.Locale.ROOT, "pages %d Mo / limite %d Mo (reste %d Mo) ; TV libre %d Mo, réserve système %d Mo",
                            st.used >> 20, st.limit >> 20, st.remaining() >> 20, st.free >> 20, st.reserve >> 20));
                    break;
                }
                case "app.affichagetv.DELETE_PAGE":
                    setResultData(Pages.delete(context, intent.getStringExtra("name")) ? "ok" : "introuvable");
                    break;
                case "app.affichagetv.LIST_PAGES": {
                    StringBuilder sb = new StringBuilder();
                    for (Pages.Info p : Pages.list(context)) sb.append(p.address).append(p.builtin ? " (intégrée)" : " (" + p.size + " o)").append('\n');
                    setResultData(sb.toString().trim());
                    break;
                }
                case "app.affichagetv.STATUS":
                    setResultData(s == null ? "arrêté" : s.status().toString());
                    break;
                default:
                    setResultData("action inconnue");
            }
        } catch (Exception e) {
            Log.w(PlayerService.TAG, "commande ADB refusée : " + e);
            setResultData("erreur : " + e.getMessage());
        }
    }
}
