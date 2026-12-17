package app.affichagetv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.List;

/**
 * Le chef d'orchestre : fait tourner la playlist, applique les plages horaires et la pause télécommande,
 * et héberge l'admin web. Un seul exemplaire, joignable par {@link #get()} depuis les écrans et l'admin.
 */
public class PlayerService extends Service {

    static final String TAG = "Affichage";
    static final String EXTRA_BOOT = "boot";
    private static final String CHANNEL = "affichage";
    private static final long TICK_MS = 5_000;

    private static volatile PlayerService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private final Runnable onConfigChanged = () -> handler.post(this::reloadConfig);

    /** Sortie de veille (TCL : « éteindre » à la télécommande = veille, pas redémarrage) et mise en veille. */
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) handler.post(PlayerService.this::onScreenOn);
            else if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) handler.post(() -> screenOff = true);
        }
    };
    private boolean screenOff;

    private Config cfg;
    private AdminServer admin;

    /** Position dans la playlist (index dans cfg.items). */
    private int current = -1;
    private long itemStartedAt;          // elapsedRealtime
    private long pauseUntil;             // elapsedRealtime, 0 = pas de pause
    private long startNotBefore;         // délai au démarrage de la TV
    private String state = "arrêté";
    private boolean outsideApplied;

    static PlayerService get() {
        return instance;
    }

    static void start(Context c, boolean boot) {
        Intent i = new Intent(c, PlayerService.class).putExtra(EXTRA_BOOT, boot);
        c.startForegroundService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        cfg = Config.load(this);
        Config.addListener(onConfigChanged);
        goForeground();
        restartAdmin();
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, f);
    }

    /** Au démarrage comme à la sortie de veille : on repart de la première source après le délai réglé. */
    private void restartFromTop() {
        startNotBefore = SystemClock.elapsedRealtime() + cfg.bootDelaySeconds * 1000L;
        current = -1;
        pauseUntil = 0;
        outsideApplied = false;
    }

    private void onScreenOn() {
        screenOff = false;
        restartFromTop();
        Log.i(TAG, "allumage de l'écran : première source dans " + cfg.bootDelaySeconds + " s");
        tick();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean boot = intent != null && intent.getBooleanExtra(EXTRA_BOOT, false);
        if (boot) {
            restartFromTop();
            Log.i(TAG, "démarrage TV : affichage dans " + cfg.bootDelaySeconds + " s");
        }
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        Config.removeListener(onConfigChanged);
        unregisterReceiver(screen);
        if (admin != null) admin.stop();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Affichage", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Affichage TV")
                .setContentText("Alternance des sources")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }

    private void reloadConfig() {
        int oldPort = cfg.adminPort;
        String oldPassword = cfg.adminPassword;
        cfg = Config.load(this);
        if (cfg.adminPort != oldPort || !cfg.adminPassword.equals(oldPassword)) restartAdmin();
        if (current >= cfg.items.size()) current = -1;
        outsideApplied = false;
        tick();
    }

    private void restartAdmin() {
        if (admin != null) admin.stop();
        admin = new AdminServer(this, cfg.adminPort);
        admin.start();
    }

    // --- Commandes (écrans, admin, télécommande) ---

    /** Quelqu'un utilise la télécommande : on suspend l'alternance. */
    void userActivity() {
        handler.post(() -> {
            if (cfg.pauseMinutes <= 0 || !cfg.enabled) return;
            pauseUntil = SystemClock.elapsedRealtime() + cfg.pauseMinutes * 60_000L;
        });
    }

    void pause(int minutes) {
        handler.post(() -> {
            pauseUntil = SystemClock.elapsedRealtime() + Math.max(1, minutes) * 60_000L;
            tick();
        });
    }

    void resume() {
        handler.post(() -> {
            pauseUntil = 0;
            startNotBefore = 0;
            showCurrent();
            tick();
        });
    }

    void next() {
        handler.post(() -> {
            pauseUntil = 0;
            startNotBefore = 0;
            advance();
            tick();
        });
    }

    void show(int index) {
        handler.post(() -> {
            if (index < 0 || index >= cfg.items.size()) return;
            pauseUntil = 0;
            startNotBefore = 0;
            current = index;
            showCurrent();
            tick();
        });
    }

    JSONObject status() {
        JSONObject o = new JSONObject();
        try {
            long now = SystemClock.elapsedRealtime();
            o.put("state", state);
            o.put("enabled", cfg.enabled);
            o.put("current", current);
            if (current >= 0 && current < cfg.items.size()) {
                Config.Item it = cfg.items.get(current);
                o.put("currentLabel", it.title());
                long left = itemStartedAt + it.minutes * 60_000L - now;
                o.put("secondsLeft", Math.max(0, left / 1000));
            }
            o.put("pauseSecondsLeft", pauseUntil > now ? (pauseUntil - now) / 1000 : 0);
        } catch (JSONException ignored) {
            // Les clés sont fixes : ne peut pas arriver.
        }
        return o;
    }

    String stateText() {
        return state;
    }

    // --- Boucle ---

    private void tick() {
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, TICK_MS);
        long now = SystemClock.elapsedRealtime();

        if (!cfg.enabled) {
            state = "désactivé";
            return;
        }
        if (screenOff) {
            state = "TV en veille";
            return;
        }
        if (now < startNotBefore) {
            state = "allumage de la TV";
            return;
        }
        if (!cfg.inSchedule(Calendar.getInstance())) {
            applyOutside();
            return;
        }
        if (outsideApplied) {
            // On revient dans la plage horaire : on reprend la playlist depuis le début.
            outsideApplied = false;
            current = -1;
        }
        if (pauseUntil > now) {
            state = "en pause (télécommande)";
            return;
        }
        if (pauseUntil != 0) {
            // Fin de pause : on remet la source en cours.
            pauseUntil = 0;
            showCurrent();
            return;
        }
        List<Integer> active = cfg.activeIndexes();
        if (active.isEmpty()) {
            state = "playlist vide";
            return;
        }
        if (current < 0 || !active.contains(current)) {
            current = active.get(0);
            showCurrent();
            return;
        }
        Config.Item it = cfg.items.get(current);
        if (now - itemStartedAt >= it.minutes * 60_000L) {
            advance();
        } else {
            state = "lecture : " + it.title();
        }
    }

    private void advance() {
        List<Integer> active = cfg.activeIndexes();
        if (active.isEmpty()) return;
        int pos = active.indexOf(current);
        current = active.get((pos + 1) % active.size());
        showCurrent();
    }

    private void applyOutside() {
        if (outsideApplied) return;
        outsideApplied = true;
        switch (cfg.outside) {
            case Config.OUTSIDE_BLACK:
                state = "hors plage : écran noir";
                PlayerActivity.showBlack(this);
                break;
            case Config.OUTSIDE_ITEM:
                if (cfg.outsideItem >= 0 && cfg.outsideItem < cfg.items.size()) {
                    current = cfg.outsideItem;
                    showCurrent();
                }
                state = "hors plage : source fixe";
                break;
            default:
                state = "hors plage : arrêté";
                break;
        }
    }

    private void showCurrent() {
        if (current < 0 || current >= cfg.items.size()) return;
        Config.Item it = cfg.items.get(current);
        itemStartedAt = SystemClock.elapsedRealtime();
        state = "lecture : " + it.title();
        Log.i(TAG, "source " + current + " : " + it.type + " " + it.value);
        boolean ok;
        switch (it.type) {
            case Config.TYPE_INPUT:
                ok = Sources.openInput(this, it.value, cfg.tvApp);
                break;
            case Config.TYPE_APP:
                ok = Sources.openApp(this, it.value);
                break;
            default:
                // Seulement les pages dans leurs dates de diffusion du jour.
                PlayerActivity.showWeb(this, String.join(" | ", cfg.livePages(it, Calendar.getInstance())), it.rotateSeconds);
                ok = true;
                break;
        }
        if (!ok) {
            state = "échec : " + it.title();
            Log.w(TAG, "impossible d'ouvrir " + it.value);
        }
    }
}
