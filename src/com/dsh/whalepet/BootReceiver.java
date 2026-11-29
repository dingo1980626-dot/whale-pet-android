package com.dsh.whalepet;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/** 开机后把上次在跑的桌宠放回来（要用户先给过悬浮权限）。 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        boolean wasActive = context.getSharedPreferences("whale", Context.MODE_PRIVATE)
                .getBoolean("active", false);
        if (!wasActive || !Settings.canDrawOverlays(context)) return;
        Intent start = new Intent(context, PetService.class).setAction(PetService.ACTION_SHOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(start);
        } else {
            context.startService(start);
        }
    }
}
