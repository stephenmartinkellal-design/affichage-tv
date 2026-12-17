package app.affichagetv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Plein écran : une page web, la page de test intégrée ou un écran noir. Menu (ou OK maintenu) ouvre les réglages.
 * Ouverte à la main depuis l'accueil, elle (re)lance l'alternance.
 */
public class PlayerActivity extends Activity {

    private static final String EXTRA_MODE = "mode";
    private static final String EXTRA_URL = "url";
    private static final String MODE_WEB = "web";
    private static final String MODE_BLACK = "black";
    /** Page intégrée par défaut (horloge). Toute adresse « about:nom » ouvre la page nom.html intégrée. */
    static final String BUILTIN = "about:horloge";
    private static final String ASSET_PREFIX = "file:///android_asset/";

    /** about:nom → page nom.html intégrée à l'appli ; les autres adresses restent telles quelles. */
    static String resolve(String address) {
        if (address.startsWith("about:") && address.length() > 6 && !address.equals("about:blank")) {
            return ASSET_PREFIX + address.substring(6) + ".html";
        }
        return address;
    }

    private static final String EXTRA_ROTATE = "rotate";
    private static final long FADE_MS = 400;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable reload = this::reloadPage;
    private final Runnable rotate = this::nextPage;
    private WebView web;
    private TextView message;
    private String url;
    private boolean okHeld;
    /** Pages de la source web en cours (plusieurs = elles tournent toutes les rotateMs). */
    private final List<String> pages = new ArrayList<>();
    private int pageIndex;
    private long rotateMs;

    /** value : une adresse, ou plusieurs séparées par « | » qui tournent toutes les rotateSeconds. */
    static void showWeb(Context c, String value, int rotateSeconds) {
        c.startActivity(new Intent(c, PlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_MODE, MODE_WEB).putExtra(EXTRA_URL, value).putExtra(EXTRA_ROTATE, rotateSeconds));
    }

    static void showBlack(Context c) {
        c.startActivity(new Intent(c, PlayerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_MODE, MODE_BLACK));
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setAllowFileAccess(true);
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) {
                    showMessage("Page injoignable : " + url + "\n" + err.getDescription()
                            + "\nNouvel essai dans une minute.");
                    handler.removeCallbacks(reload);
                    handler.postDelayed(reload, 60_000);
                }
            }

            @Override
            public void onPageFinished(WebView view, String loaded) {
                if (loaded.startsWith("http")) message.setVisibility(View.GONE);
                web.animate().alpha(1f).setDuration(FADE_MS).start();
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        message = new TextView(this);
        message.setTextColor(Color.WHITE);
        message.setTextSize(22);
        message.setPadding(60, 60, 60, 60);
        message.setBackgroundColor(0xCC000000);
        message.setVisibility(View.GONE);
        root.addView(message, new FrameLayout.LayoutParams(-1, -2));
        setContentView(root);

        PlayerService.start(this, false);
        handle(getIntent(), savedInstanceState == null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(reload);
        handler.removeCallbacks(rotate);
        web.destroy();
        super.onDestroy();
    }

    private void handle(Intent intent, boolean fresh) {
        String mode = intent.getStringExtra(EXTRA_MODE);
        if (MODE_WEB.equals(mode)) {
            setPages(intent.getStringExtra(EXTRA_URL), intent.getIntExtra(EXTRA_ROTATE, 40));
        } else if (MODE_BLACK.equals(mode)) {
            url = null;
            pages.clear();
            handler.removeCallbacks(rotate);
            handler.removeCallbacks(reload);
            web.loadUrl("about:blank");
            message.setVisibility(View.GONE);
        } else if (fresh) {
            // Ouverte depuis l'accueil : on (re)démarre l'alternance là où elle en était.
            Config cfg = Config.load(this);
            if (!cfg.enabled) {
                setPages(BUILTIN, 0);
                showMessage("Affichage désactivé. Appuyez sur Menu (ou maintenez OK) pour les réglages.");
            } else {
                handler.postDelayed(() -> {
                    PlayerService s = PlayerService.get();
                    if (s != null) s.resume();
                }, 500);
            }
        }
    }

    /** Nouvelle source web : sa première page, puis les suivantes toutes les rotateSeconds s'il y en a plusieurs. */
    private void setPages(String value, int rotateSeconds) {
        pages.clear();
        if (value != null) {
            for (String p : value.split("\\|")) if (!p.trim().isEmpty()) pages.add(p.trim());
        }
        if (pages.isEmpty()) pages.add(BUILTIN);
        pageIndex = 0;
        rotateMs = Math.max(5, rotateSeconds) * 1000L;
        handler.removeCallbacks(rotate);
        load(pages.get(0));
        if (pages.size() > 1) handler.postDelayed(rotate, rotateMs);
    }

    private void nextPage() {
        if (pages.size() < 2) return;
        pageIndex = (pageIndex + 1) % pages.size();
        String next = pages.get(pageIndex);
        // Fondu : on éteint, on charge, la page se rallume une fois prête (onPageFinished).
        web.animate().alpha(0f).setDuration(FADE_MS).withEndAction(() -> load(next)).start();
        handler.postDelayed(rotate, rotateMs);
    }

    private void load(String target) {
        url = target == null || target.isEmpty() ? BUILTIN : target;
        message.setVisibility(View.GONE);
        Config cfg = Config.load(this);
        web.setInitialScale(cfg.webZoom == 100 ? 0 : cfg.webZoom);
        if (url.startsWith(Pages.UPLOAD_PREFIX)) {
            loadUploaded(url.substring(Pages.UPLOAD_PREFIX.length()));
        } else {
            web.loadUrl(resolve(url));
        }
        handler.removeCallbacks(reload);
        if (cfg.reloadMinutes > 0) handler.postDelayed(reload, cfg.reloadMinutes * 60_000L);
    }

    /** Page envoyée depuis l'admin web : un fichier HTML tel quel, ou une image centrée plein écran sur fond noir. */
    private void loadUploaded(String name) {
        java.io.File f = Pages.uploaded(this, name);
        if (f == null || !f.exists()) {
            web.loadUrl("about:blank");
            showMessage("Page introuvable : " + name + "\nElle a peut-être été supprimée dans l'admin web.");
            return;
        }
        if (Pages.isImage(name)) {
            String html = "<!doctype html><html><head><meta name=\"viewport\" content=\"width=1920\"><style>"
                    + "html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}"
                    + "img{width:100%;height:100%;object-fit:contain;display:block}</style></head>"
                    + "<body><img src=\"" + name + "\" alt=\"\"></body></html>";
            web.loadDataWithBaseURL("file://" + f.getParent() + "/", html, "text/html", "utf-8", null);
        } else {
            web.loadUrl("file://" + f.getAbsolutePath());
        }
    }

    private void reloadPage() {
        if (url != null) load(url);
    }

    private void showMessage(String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            openSettings();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.getRepeatCount() == 0) {
                event.startTracking();
                okHeld = false;
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            okHeld = true;
            openSettings();
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) && !okHeld) {
            // OK court : transmis à la page (liens, boutons).
            web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
