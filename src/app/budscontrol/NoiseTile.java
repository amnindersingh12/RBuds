// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import java.io.IOException;

/** Tap to step ANC, transparent, off. Hold to open the app. */
public class NoiseTile extends TileService {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile boolean busy;

    /** Shows the last known mode at once, then asks the earbuds, unless they answered a moment ago. */
    @Override public void onStartListening() {
        show(null);
        if (busy || !Buds.allowed(this) || !Link.headphonesConnected(this)) return;
        busy = true;
        Link.IO.execute(() -> {
            try { Buds.read(this, 20_000); }
            catch (IOException ignored) { }                     // another app may be holding them: keep the last known mode
            finally { busy = false; }
            ui.post(() -> show(null));
        });
    }

    @Override public void onClick() {
        if (!Buds.allowed(this)) {
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34)
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
            else startActivityAndCollapse(i);
            return;
        }
        show("Switching…");
        Link.IO.execute(() -> {
            String error = null;
            try { Buds.nextMode(this); }
            catch (IOException e) { error = "No answer"; }
            String msg = error;
            ui.post(() -> show(msg));
        });
    }

    private void show(String message) {
        Tile t = getQsTile();
        if (t == null) return;
        int mode = Buds.mode(this);
        boolean here = Link.headphonesConnected(this);
        t.setLabel("Noise control");
        t.setSubtitle(message != null ? message : !Buds.allowed(this) ? "Tap to set up" : !here ? "Not connected" : mode == 0 ? null : Buds.MODES[mode]);
        t.setIcon(Icon.createWithResource(this, Buds.MODE_ICONS[mode]));
        t.setState(here && (mode == 1 || mode == 3 || mode == 4) ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
}
