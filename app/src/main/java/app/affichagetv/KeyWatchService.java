package app.affichagetv;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Voit passer les touches de la télécommande, quelle que soit l'appli à l'écran (HDMI compris), pour mettre
 * l'alternance en pause. Ne consomme jamais une touche : elle continue vers l'appli comme d'habitude.
 */
public class KeyWatchService extends AccessibilityService {

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            PlayerService s = PlayerService.get();
            if (s != null) s.userActivity();
        }
        return false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Seules les touches nous intéressent.
    }

    @Override
    public void onInterrupt() {
    }
}
