package cn.metty.avalon;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机恢复：把悬浮球拉起来（白名单服务在 M3 接入后同在此处 sync）。 */
public final class StartupReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        OverlayService.sync(context);
    }
}
