package cn.metty.avalon;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 无障碍 toggle 重挂的进程外写回兜底：由 +800ms 闹钟拉起（可能启动全新进程），幂等写回本组件。 */
public final class RebindReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        SelfEnable.writeBack(context, context.getPackageName() + SelfEnable.COMP_SUFFIX);
    }
}
