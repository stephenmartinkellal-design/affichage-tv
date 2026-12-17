package app.affichagetv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Au démarrage de la TV : lance l'alternance après le délai réglé (le temps que le Wi-Fi et l'HDMI soient prêts). */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        PlayerService.start(context, true);
    }
}
