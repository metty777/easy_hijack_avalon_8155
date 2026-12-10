package cn.metty.avalon;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 关防火墙脚本的落盘与结果回读。
 *
 * 形态刻意选「脚本文件 + 控制台只跑一条 sh」：完整版在这个控制台里实证能跑的是
 * `sh /sdcard/c2/daemon.sh` 这种单条命令；控制台对 `;`、`$(...)`、管道的支持未验证，
 * 把逻辑全放进脚本可以把不确定性收敛到零。
 */
final class FwScripts {
    static final String DIR = "/sdcard/c2";
    static final String SCRIPT = DIR + "/fw.sh";
    static final String STATE = "/sdcard/c2d";
    static final String RESULT = STATE + "/fw_result";
    private static final String ASSET = "scripts/fw.sh";

    private FwScripts() { }

    /** 脚本就位（内容不一致才写，幂等）。返回 false = 没有存储权限。 */
    static boolean ensure(Context context) {
        try {
            File dir = new File(DIR);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return false;
            File state = new File(STATE);
            if (!state.isDirectory() && !state.mkdirs() && !state.isDirectory()) return false;
            String bundled = asset(context);
            if (bundled == null) return false;
            String existing = read(new File(SCRIPT));
            if (bundled.equals(existing)) return true;
            File script = new File(SCRIPT);
            try (FileOutputStream out = new FileOutputStream(script)) {
                out.write(bundled.getBytes(StandardCharsets.UTF_8));
            }
            // /sdcard 是 FUSE 权限：放行 others 读，否则 uid1000 的控制台读不到这个脚本。
            script.setReadable(true, false);
            return true;
        } catch (IOException | RuntimeException broken) {
            return false;
        }
    }

    static void clearResult() {
        try { new File(RESULT).delete(); } catch (RuntimeException ignored) { }
    }

    /** 控制台写入的 HTTP 码（"204"/"200"/"000"…）；未写入返回 ""。 */
    static String readResult() {
        String text = read(new File(RESULT));
        return text == null ? "" : text.trim();
    }

    /** 结果码的人话判定。 */
    static boolean reachable(String code) {
        return "204".equals(code) || "200".equals(code) || "301".equals(code) || "302".equals(code);
    }

    static String describe(String code) {
        if (code == null || code.isEmpty()) return "控制台没有回传结果";
        if ("204".equals(code) || "200".equals(code)) return "外网已通（HTTP " + code + "）";
        if ("301".equals(code) || "302".equals(code)) return "外网已通（HTTP " + code + "）";
        if ("000".equals(code)) return "未放行：探测超时（防火墙仍在，或本机无网）";
        return "未放行：HTTP " + code;
    }

    private static String asset(Context context) {
        try (InputStream in = context.getAssets().open(ASSET)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) bytes.write(buffer, 0, read);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException broken) {
            return null;
        }
    }

    private static String read(File file) {
        if (!file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) bytes.write(buffer, 0, read);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException broken) {
            return null;
        }
    }
}
