package cn.metty.avalon;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机恢复：悬浮球 + 自动白名单两个常驻服务一起拉起来。 */
public final class StartupReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        OverlayService.sync(context);
        GuardianService.sync(context);
    }
}
