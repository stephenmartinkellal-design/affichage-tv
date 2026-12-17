package app.affichagetv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

/** Réglages sur la TV, à la télécommande : playlist, plages horaires, options, sécurité. */
public class SettingsActivity extends Activity {

    private static final String[] DAY_NAMES = {"Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche"};
    private static final String[] DAY_SHORT = {"lun", "mar", "mer", "jeu", "ven", "sam", "dim"};

    private Config cfg;
    private LinearLayout col;
    private String focusTag;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = Config.load(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0D1F3C);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(80, 50, 80, 80);
        scroll.addView(col);
        setContentView(scroll);
        PlayerService.start(this, false);
        if (cfg.pin.isEmpty()) build();
        else askPin();
    }

    /**
     * Écran rouvert après être resté en arrière-plan : on repart de la config enregistrée (et du code PIN).
     * Sinon, une modification ferait réenregistrer l'ancienne config par-dessus celle envoyée entre-temps (ADB, admin web).
     */
    @Override
    protected void onRestart() {
        super.onRestart();
        recreate();
    }

    /** Retour : on quitte les réglages et l'affichage repart aussitôt (sans attendre la fin de la pause télécommande). */
    @Override
    public void onBackPressed() {
        PlayerService s = PlayerService.get();
        if (s != null) s.resume();
        finish();
    }

    // --- Accès ---

    private void askPin() {
        EditText in = edit("", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        enterValidates(new AlertDialog.Builder(this).setTitle("Code PIN des réglages").setView(in)
                .setPositiveButton("Valider", (d, w) -> {
                    if (in.getText().toString().equals(cfg.pin)) build();
                    else {
                        Toast.makeText(this, "Code incorrect", Toast.LENGTH_SHORT).show();
                        finish();
                    }
                })
                .setNegativeButton("Annuler", (d, w) -> finish())
                .setOnCancelListener(d -> finish()).show(), in);
    }

    private void save() {
        cfg.save(this);
        build();
    }

    // --- Écran ---

    private void build() {
        View f = getCurrentFocus();
        if (f != null && f.getTag() != null) focusTag = String.valueOf(f.getTag());
        col.removeAllViews();

        title(getString(R.string.app_name) + " – " + cfg.displayName());
        PlayerService s = PlayerService.get();
        info("État : " + (s == null ? "démarrage…" : s.stateText()));
        String ip = ipAddress();
        info(cfg.adminPassword.isEmpty()
                ? "Admin web : désactivée (définissez un mot de passe admin ci-dessous)"
                : "Admin web : http://" + ip + ":" + cfg.adminPort + "  (utilisateur : admin)");
        info("Version " + versionName());

        LinearLayout r = row();
        button(r, "enable", "Alternance : " + (cfg.enabled ? "ACTIVE" : "ARRÊTÉE"), v -> {
            if (!cfg.enabled) {
                cfg.enabled = true;
                save();
                return;
            }
            // Arrêter l'écran d'affichage n'arrive pas par un OK de trop : on demande confirmation.
            new AlertDialog.Builder(this).setTitle("Arrêter l'alternance ?")
                    .setMessage("L'écran ne changera plus de source tant qu'elle n'est pas réactivée.")
                    .setPositiveButton("Arrêter", (d, w) -> {
                        cfg.enabled = false;
                        save();
                    })
                    .setNegativeButton("Annuler", null).show();
        });
        button(r, "start", "▶ Lancer l'affichage", v -> {
            if (PlayerService.get() != null) PlayerService.get().resume();
            finish();
        });
        button(r, "next", "Source suivante", v -> {
            if (PlayerService.get() != null) PlayerService.get().next();
            finish();
        });
        button(r, "pause", "Pause 30 min", v -> {
            if (PlayerService.get() != null) PlayerService.get().pause(30);
            toast("Alternance en pause 30 minutes");
            build();
        });

        header("Playlist (dans l'ordre)");
        if (cfg.items.isEmpty()) info("Aucune source : ajoutez-en une ci-dessous.");
        for (int k = 0; k < cfg.items.size(); k++) itemRow(k);
        r = row();
        button(r, "add_web", "+ Page web", v -> addWeb());
        button(r, "add_input", "+ Entrée TV / HDMI", v -> pickInput(null));
        button(r, "add_app", "+ Application", v -> pickApp(null));

        header("Tuiles disponibles");
        info("OK sur une tuile : l'ajouter à l'affichage (☑) ou l'en retirer (☐). « Supprimer » l'enlève de la liste.");
        for (Pages.Info p : Pages.list(this)) tileRow(p);
        if (!cfg.hiddenPages.isEmpty()) {
            r = row();
            button(r, "tiles_restore", "Remettre une tuile retirée (" + cfg.hiddenPages.size() + ")", v -> pickRestore());
        }

        header("Horaires de l'alternance");
        info("N'allume pas et n'éteint pas la TV. Allumage automatique de la TV : "
                + (cfg.powerEnabled ? cfg.powerOn + " – " + cfg.powerOff + ", " + daysText(cfg.powerDays) : "désactivé")
                + " (réglable dans l'admin web).");
        r = row();
        button(r, "sched", "Plage horaire : " + (cfg.scheduleEnabled ? "OUI" : "NON (toujours)"), v -> {
            cfg.scheduleEnabled = !cfg.scheduleEnabled;
            save();
        });
        if (cfg.scheduleEnabled) {
            button(r, "days", "Jours : " + daysText(), v -> pickDays());
            button(r, "start_t", "Début : " + cfg.start, v -> askTime("Heure de début (HH:MM)", cfg.start, t -> cfg.start = t));
            button(r, "end_t", "Fin : " + cfg.end, v -> askTime("Heure de fin (HH:MM)", cfg.end, t -> cfg.end = t));
            r = row();
            button(r, "outside", "Hors plage : " + outsideText(), v -> pickOutside());
        }

        header("Options");
        r = row();
        button(r, "name", "Nom de l'écran : " + cfg.displayName(),
                v -> askText("Nom de cet écran (pour distinguer les TV)", cfg.screenName, t -> cfg.screenName = Config.cleanName(t)));
        r = row();
        button(r, "pause_min", "Pause télécommande : " + (cfg.pauseMinutes == 0 ? "non" : cfg.pauseMinutes + " min"),
                v -> askInt("Pause après usage de la télécommande (minutes, 0 = jamais)", cfg.pauseMinutes, n -> cfg.pauseMinutes = n));
        button(r, "reload", "Recharger la page : " + (cfg.reloadMinutes == 0 ? "jamais" : "toutes les " + cfg.reloadMinutes + " min"),
                v -> askInt("Recharger la page web toutes les … minutes (0 = jamais)", cfg.reloadMinutes, n -> cfg.reloadMinutes = n));
        r = row();
        button(r, "zoom", "Zoom page : " + cfg.webZoom + " %", v -> askInt("Zoom des pages web (%)", cfg.webZoom, n -> cfg.webZoom = n));
        button(r, "boot", "Délai à l'allumage : " + cfg.bootDelaySeconds + " s",
                v -> askInt("Attente après l'allumage ou la sortie de veille avant d'afficher la 1re source (secondes)", cfg.bootDelaySeconds, n -> cfg.bootDelaySeconds = n));
        button(r, "tvapp", "Appli TV : " + (cfg.tvApp.isEmpty() ? "automatique" : cfg.tvApp),
                v -> askText("Appli qui ouvre les entrées TV (vide = automatique)", cfg.tvApp, t -> cfg.tvApp = t.trim()));

        header("Sécurité");
        r = row();
        button(r, "pin", "Code PIN : " + (cfg.pin.isEmpty() ? "aucun" : "défini"),
                v -> askSecret("Nouveau code PIN (vide = aucun)", true, t -> cfg.pin = t));
        button(r, "admin_pw", "Mot de passe admin : " + (cfg.adminPassword.isEmpty() ? "aucun (admin coupée)" : "défini"),
                v -> askSecret("Mot de passe de l'admin web (vide = admin coupée)", false, t -> cfg.adminPassword = t));
        button(r, "port", "Port admin : " + cfg.adminPort, v -> askInt("Port de l'admin web", cfg.adminPort, n -> cfg.adminPort = n));

        header("Détection de la télécommande");
        boolean watch = keyWatchEnabled();
        info(watch ? "Active : l'alternance se met en pause quand quelqu'un utilise la télécommande."
                : "Inactive : activez « " + getString(R.string.keywatch_name) + " » dans Accessibilité.");
        if (!watch) {
            r = row();
            button(r, "a11y", "Ouvrir Accessibilité", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        }

        // À l'ouverture, la sélection part de « Lancer l'affichage » (pas du bouton qui arrête l'alternance).
        View again = col.findViewWithTag(focusTag != null ? focusTag : "start");
        if (again != null) again.requestFocus();
    }

    private void itemRow(int k) {
        Config.Item it = cfg.items.get(k);
        LinearLayout r = row();
        String kind = Config.TYPE_INPUT.equals(it.type) ? "Entrée TV" : Config.TYPE_APP.equals(it.type) ? "Appli" : "Web";
        button(r, "item" + k, (k + 1) + ". " + (it.enabled ? "" : "(désactivée) ") + it.title() + " · " + kind
                + " · " + it.minutes + " min"
                + (Config.TYPE_WEB.equals(it.type) && it.pages().size() > 1
                        ? " · " + it.pages().size() + " pages / " + it.rotateSeconds + " s" : ""),
                v -> editItem(k)).setMinWidth(820);   // place pour « Supprimer » en entier
        button(r, "up" + k, "▲", v -> move(k, -1));
        button(r, "down" + k, "▼", v -> move(k, 1));
        button(r, "on" + k, it.enabled ? "Désactiver" : "Activer", v -> {
            it.enabled = !it.enabled;
            save();
        });
        button(r, "del" + k, "Supprimer", v -> new AlertDialog.Builder(this)
                .setTitle("Supprimer « " + it.title() + " » ?")
                .setPositiveButton("Supprimer", (d, w) -> {
                    cfg.items.remove(k);
                    save();
                })
                .setNegativeButton("Annuler", null).show());
    }

    private static String tileName(String address) {
        return address.replaceFirst("^(about|page):", "").replaceFirst("\\.html?$", "");
    }

    /** Une tuile de la bibliothèque : case à cocher (affichée ou non) et suppression avec confirmation. */
    private void tileRow(Pages.Info p) {
        boolean on = false;
        for (Config.Item it : cfg.items) on |= Config.TYPE_WEB.equals(it.type) && it.pages().contains(p.address);
        boolean live = cfg.pageLive(p.address, java.util.Calendar.getInstance());
        LinearLayout r = row();
        button(r, "tile_" + p.address, (on ? "☑  " : "☐  ") + tileName(p.address) + (on && !live ? " · hors période" : ""), v -> {
            cfg.toggleTile(p.address);
            save();
        }).setMinWidth(900);
        button(r, "tiledel_" + p.address, "Supprimer", v -> new AlertDialog.Builder(this)
                .setTitle("Supprimer la tuile « " + tileName(p.address) + " » ?")
                .setMessage(p.builtin
                        ? "Elle disparaît de l'affichage et de la liste. Vous pourrez la remettre avec « Remettre une tuile retirée »."
                        : "Elle disparaît de l'affichage et de la liste, et son fichier est effacé de cette TV. C'est définitif.")
                .setPositiveButton("Supprimer", (d, w) -> {
                    boolean ok = Pages.delete(this, p.address);
                    cfg = Config.load(this);
                    focusTag = null;
                    build();
                    toast(ok ? "Tuile supprimée ✓" : "Suppression impossible");
                })
                .setNegativeButton("Annuler", null).show().getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());
    }

    private void pickRestore() {
        String[] list = cfg.hiddenPages.toArray(new String[0]), names = new String[list.length];
        for (int k = 0; k < list.length; k++) names[k] = tileName(list[k]);
        new AlertDialog.Builder(this).setTitle("Remettre une tuile").setItems(names, (d, w) -> {
            Pages.restore(this, list[w]);
            cfg = Config.load(this);
            build();
        }).setNegativeButton("Annuler", null).show();
    }

    private void move(int k, int dir) {
        int j = k + dir;
        if (j < 0 || j >= cfg.items.size()) return;
        Collections.swap(cfg.items, k, j);
        focusTag = (dir < 0 ? "up" : "down") + j;
        cfg.save(this);
        build();
    }

    // --- Édition des sources ---

    private void addWeb() {
        Config.Item it = new Config.Item();
        it.type = Config.TYPE_WEB;
        it.value = "https://";
        itemDialog(it, true);
    }

    private void editItem(int k) {
        itemDialog(cfg.items.get(k), false);
    }

    /** Nom, adresse (web) et durée d'une source. Pour une entrée ou une appli, la source se change par une liste. */
    private void itemDialog(Config.Item it, boolean isNew) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        TextView l1 = label("Nom affiché");
        EditText name = edit(it.label, InputType.TYPE_CLASS_TEXT);
        box.addView(l1);
        box.addView(name);
        EditText value = null;
        EditText rotate = null;
        if (Config.TYPE_WEB.equals(it.type)) {
            box.addView(label("Adresse(s) : une page, ou plusieurs séparées par « | » qui tournent. Pages intégrées : "
                    + "about:exemple-evenement, about:exemple-noel, " + PlayerActivity.BUILTIN + " (test)"));
            value = edit(it.value, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            box.addView(value);
            box.addView(label("Rotation entre les pages (secondes)"));
            rotate = edit(String.valueOf(it.rotateSeconds), InputType.TYPE_CLASS_NUMBER);
            box.addView(rotate);
        } else {
            box.addView(label("Source : " + (Config.TYPE_INPUT.equals(it.type)
                    ? Sources.inputLabel(this, it.value) : Sources.appLabel(this, it.value))));
        }
        box.addView(label("Durée d'affichage (minutes)"));
        EditText minutes = edit(String.valueOf(it.minutes), InputType.TYPE_CLASS_NUMBER);
        box.addView(minutes);
        EditText valueField = value;
        EditText rotateField = rotate;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(isNew ? "Nouvelle source" : "Modifier la source")
                .setView(box)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    it.label = name.getText().toString().trim();
                    if (valueField != null) it.value = valueField.getText().toString().trim();
                    if (rotateField != null) it.rotateSeconds = parse(rotateField.getText().toString(), it.rotateSeconds, 5, 3600);
                    it.minutes = parse(minutes.getText().toString(), it.minutes, 1, 1440);
                    if (isNew) cfg.items.add(it);
                    save();
                })
                .setNegativeButton("Annuler", null);
        if (!isNew && !Config.TYPE_WEB.equals(it.type)) {
            b.setNeutralButton("Changer la source", (d, w) -> {
                if (Config.TYPE_INPUT.equals(it.type)) pickInput(it);
                else pickApp(it);
            });
        }
        b.show();
    }

    private void pickInput(Config.Item existing) {
        List<Sources.Choice> list = Sources.inputs(this);
        if (list.isEmpty()) {
            toast("Aucune entrée TV trouvée");
            return;
        }
        String[] names = new String[list.size()];
        for (int k = 0; k < names.length; k++) names[k] = list.get(k).label;
        new AlertDialog.Builder(this).setTitle("Entrée TV").setItems(names, (d, w) -> {
            Config.Item it = existing != null ? existing : new Config.Item();
            it.type = Config.TYPE_INPUT;
            it.value = list.get(w).value;
            if (it.label.isEmpty()) it.label = list.get(w).label;
            if (existing == null) itemDialog(it, true);
            else save();
        }).show();
    }

    private void pickApp(Config.Item existing) {
        List<Sources.Choice> list = Sources.apps(this);
        String[] names = new String[list.size()];
        for (int k = 0; k < names.length; k++) names[k] = list.get(k).label;
        new AlertDialog.Builder(this).setTitle("Application").setItems(names, (d, w) -> {
            Config.Item it = existing != null ? existing : new Config.Item();
            it.type = Config.TYPE_APP;
            it.value = list.get(w).value;
            if (it.label.isEmpty()) it.label = list.get(w).label;
            if (existing == null) itemDialog(it, true);
            else save();
        }).show();
    }

    // --- Plages horaires ---

    private String daysText() {
        return daysText(cfg.days);
    }

    private static String daysText(String days) {
        StringBuilder sb = new StringBuilder();
        for (int d = 1; d <= 7; d++) {
            if (days.indexOf((char) ('0' + d)) >= 0) sb.append(sb.length() == 0 ? "" : " ").append(DAY_SHORT[d - 1]);
        }
        return sb.length() == 0 ? "aucun" : sb.toString();
    }

    private void pickDays() {
        boolean[] checked = new boolean[7];
        for (int d = 0; d < 7; d++) checked[d] = cfg.days.indexOf((char) ('1' + d)) >= 0;
        new AlertDialog.Builder(this).setTitle("Jours de l'alternance")
                .setMultiChoiceItems(DAY_NAMES, checked, (d, w, on) -> checked[w] = on)
                .setPositiveButton("Valider", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; k < 7; k++) if (checked[k]) sb.append((char) ('1' + k));
                    cfg.days = sb.toString();
                    save();
                })
                .setNegativeButton("Annuler", null).show();
    }

    private String outsideText() {
        switch (cfg.outside) {
            case Config.OUTSIDE_BLACK: return "écran noir";
            case Config.OUTSIDE_ITEM:
                return cfg.outsideItem < cfg.items.size() ? "rester sur « " + cfg.items.get(cfg.outsideItem).title() + " »"
                        : "rester sur une source";
            default: return "ne rien faire";
        }
    }

    private void pickOutside() {
        String[] opts = {"Ne rien faire (la TV reste où elle est)", "Écran noir", "Rester sur une source…"};
        new AlertDialog.Builder(this).setTitle("En dehors des horaires").setItems(opts, (d, w) -> {
            if (w == 0) cfg.outside = Config.OUTSIDE_STOP;
            else if (w == 1) cfg.outside = Config.OUTSIDE_BLACK;
            else {
                String[] names = new String[cfg.items.size()];
                for (int k = 0; k < names.length; k++) names[k] = cfg.items.get(k).title();
                new AlertDialog.Builder(this).setTitle("Source hors horaires").setItems(names, (d2, w2) -> {
                    cfg.outside = Config.OUTSIDE_ITEM;
                    cfg.outsideItem = w2;
                    save();
                }).show();
                return;
            }
            save();
        }).show();
    }

    // --- Saisies ---

    private interface IntSetter { void set(int v); }
    private interface TextSetter { void set(String v); }

    private void askInt(String title, int current, IntSetter setter) {
        EditText in = edit(String.valueOf(current), InputType.TYPE_CLASS_NUMBER);
        enterValidates(new AlertDialog.Builder(this).setTitle(title).setView(in)
                .setPositiveButton("Valider", (d, w) -> {
                    setter.set(parse(in.getText().toString(), current, 0, 65535));
                    // Les bornes propres à chaque réglage sont appliquées au rechargement.
                    cfg = cfg.copy();
                    save();
                })
                .setNegativeButton("Annuler", null).show(), in);
    }

    private void askTime(String title, String current, TextSetter setter) {
        EditText in = edit(current, InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        enterValidates(new AlertDialog.Builder(this).setTitle(title).setView(in)
                .setPositiveButton("Valider", (d, w) -> {
                    String t = Config.validTime(in.getText().toString().trim(), null);
                    if (t == null) toast("Format attendu : HH:MM, par exemple 08:30");
                    else {
                        setter.set(t);
                        save();
                    }
                })
                .setNegativeButton("Annuler", null).show(), in);
    }

    private void askText(String title, String current, TextSetter setter) {
        EditText in = edit(current, InputType.TYPE_CLASS_TEXT);
        enterValidates(new AlertDialog.Builder(this).setTitle(title).setView(in)
                .setPositiveButton("Valider", (d, w) -> {
                    setter.set(in.getText().toString());
                    save();
                })
                .setNegativeButton("Annuler", null).show(), in);
    }

    private void askSecret(String title, boolean numeric, TextSetter setter) {
        EditText in = edit("", numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        enterValidates(new AlertDialog.Builder(this).setTitle(title).setView(in)
                .setPositiveButton("Valider", (d, w) -> {
                    setter.set(in.getText().toString());
                    save();
                    toast(in.getText().length() == 0 ? "Supprimé" : "Enregistré ✓");
                })
                .setNegativeButton("Annuler", null).show(), in);
    }

    /** Sur TV, la touche Entrée / OK du clavier à l'écran valide le dialogue (sinon Retour l'annulait sans enregistrer). */
    private static void enterValidates(AlertDialog dialog, EditText in) {
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        in.setOnEditorActionListener((v, action, event) -> {
            boolean enter = action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN);
            if (!enter) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
    }

    private static int parse(String s, int fallback, int lo, int hi) {
        try {
            return Math.max(lo, Math.min(hi, Integer.parseInt(s.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // --- Petits éléments d'interface (gros caractères, lisibles à 3 m) ---

    private void title(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(34);
        col.addView(t);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void header(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFF8FB4FF);
        t.setTextSize(24);
        t.setPadding(0, 40, 0, 10);
        col.addView(t);
    }

    private void info(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFFCCD6E8);
        t.setTextSize(18);
        t.setPadding(0, 6, 0, 6);
        col.addView(t);
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, 20, 0, 0);
        return t;
    }

    private EditText edit(String text, int type) {
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setText(text);
        e.setSelectAllOnFocus(true);
        e.setSingleLine(true);
        return e;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, 6, 0, 6);
        col.addView(r);
        return r;
    }

    private Button button(LinearLayout r, String tag, String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setTag(tag);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(28, 14, 28, 14);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, rounded(0xFF2F6BD8, 0xFFFFFFFF));
        bg.addState(new int[]{}, rounded(0xFF1A3563, 0x00000000));
        b.setBackground(bg);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, 18, 0);
        r.addView(b, lp);
        return b;
    }

    private static GradientDrawable rounded(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(18);
        g.setStroke(4, stroke);
        return g;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private boolean keyWatchEnabled() {
        String list = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return list != null && list.contains(getPackageName() + "/");
    }

    private String ipAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
            // Pas de réseau : on affiche une adresse générique.
        }
        return "<ip de la TV>";
    }
}
