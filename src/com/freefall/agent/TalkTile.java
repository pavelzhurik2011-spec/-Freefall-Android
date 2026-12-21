package com.freefall.agent;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;

/** Quick-settings tile "Freefall 说话": pull down the control centre, tap, talk. */
public class TalkTile extends TileService {
    @Override
    public void onClick() {
        Intent i = new Intent(this, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 3, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                TileService.class.getMethod("startActivityAndCollapse", PendingIntent.class).invoke(this, pi);
            } else {
                startActivityAndCollapse(i);
            }
        } catch (Throwable t) {
            startActivity(i);
        }
    }
}
