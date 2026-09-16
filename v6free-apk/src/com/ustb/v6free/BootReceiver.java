package com.ustb.v6free;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机后启动前台监控，配合 Magisk 保活脚本兜底。 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            AppLog.init(context);
            AppLog.i("boot receiver: " + action);
            MonitorService.start(context);
        }
    }
}
