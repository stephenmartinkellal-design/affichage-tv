package app.affichagetv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ce que la TV sait afficher : ses entrées (HDMI, tuner…) et ses applis, et comment les ouvrir. */
final class Sources {

    /** Un choix proposé dans les réglages : valeur à enregistrer et nom lisible. */
    static final class Choice {
        final String value;
        final String label;

        Choice(String value, String label) {
            this.value = value;
            this.label = label;
        }
    }

    private Sources() {}

    static List<Choice> inputs(Context c) {
        List<Choice> out = new ArrayList<>();
        TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return out;
        for (TvInputInfo info : tim.getTvInputList()) {
            CharSequence label = info.loadLabel(c);
            String name = label == null ? info.getId() : label.toString();
            if (info.isPassthroughInput()) name += " (entrée)";
            out.add(new Choice(info.getId(), name));
        }
        return out;
    }

    static List<Choice> apps(Context c) {
        PackageManager pm = c.getPackageManager();
        Map<String, Choice> byPackage = new LinkedHashMap<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName()) || byPackage.containsKey(pkg)) continue;
                byPackage.put(pkg, new Choice(pkg, String.valueOf(ri.loadLabel(pm))));
            }
        }
        List<Choice> out = new ArrayList<>(byPackage.values());
        Collections.sort(out, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    static String inputLabel(Context c, String id) {
        for (Choice ch : inputs(c)) if (ch.value.equals(id)) return ch.label;
        return id;
    }

    static String appLabel(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    /** Bascule sur une entrée TV : l'appli TV choisie dans les réglages l'ouvre (com.tcl.tv sur une TCL). */
    static boolean openInput(Context c, String inputId, String tvApp) {
        Intent view = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(inputId))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tvApp != null && !tvApp.isEmpty()) {
            ComponentName cn = ComponentName.unflattenFromString(tvApp);
            if (cn != null) {
                try {
                    c.startActivity(new Intent(view).setComponent(cn));
                    return true;
                } catch (Exception ignored) {
                    // L'appli TV réglée n'existe pas ou refuse : on laisse Android choisir.
                }
            }
        }
        try {
            c.startActivity(view);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean openApp(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (launch == null) launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null) return false;
        try {
            c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
