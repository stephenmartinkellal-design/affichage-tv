package app.affichagetv;

import android.content.Context;
import android.content.SharedPreferences;

/** Dernier contact et dernier ordre du serveur de pilotage (allumage / extinction), pour l'admin web. */
final class PowerReport {

    private PowerReport() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("power", Context.MODE_PRIVATE);
    }

    /** Appelé par le serveur à chaque passage (msg vide) ou après un ordre (msg = ce qui a été fait). */
    static void seen(Context c, String msg) {
        SharedPreferences.Editor e = prefs(c).edit().putLong("seen", System.currentTimeMillis());
        if (msg != null && !msg.isEmpty()) e.putString("last", msg);
        e.apply();
    }

    static long seenAt(Context c) {
        return prefs(c).getLong("seen", 0);
    }

    static String last(Context c) {
        return prefs(c).getString("last", "");
    }
}
