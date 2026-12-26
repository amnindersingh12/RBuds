// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Woken by Android when the earbuds connect, disconnect, or tell the phone a new battery level.
 * That happens anyway, so the widget, pop-up and alerts need no service, timer or wake lock of their own.
 */
public class BudsReceiver extends BroadcastReceiver {
    static final String LEVEL = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";

    @Override public void onReceive(Context c, Intent i) {
        if (!Buds.allowed(c) || !Link.isRose(i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE))) return;
        if (LEVEL.equals(i.getAction())) {
            int level = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1);
            if (level < 0) return;                              // sent on disconnect
            later(this, () -> {
                try { Buds.read(c, 60_000); }
                catch (IOException e) { Buds.checkLow(c, level, level); }   // another app holds them: use Android's number
            });
        } else {
            int state = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            if (state == BluetoothProfile.STATE_DISCONNECTED) Buds.gone(c);
            else if (state == BluetoothProfile.STATE_CONNECTED) later(this, () -> {
                try { Link.pause(1500); Buds.read(c, 5_000); Buds.showPopup(c); } catch (IOException ignored) { }
            });
        }
    }

    /** Runs a job off the main thread, inside the ten seconds Android allows a receiver. */
    static void later(BroadcastReceiver r, Runnable job) {
        PendingResult p = r.goAsync();
        AtomicBoolean done = new AtomicBoolean();
        Runnable end = () -> { if (p != null && !done.getAndSet(true)) p.finish(); };
        Link.IO.execute(() -> { try { job.run(); } finally { end.run(); } });
        new Handler(Looper.getMainLooper()).postDelayed(end, 9000);
    }
}
