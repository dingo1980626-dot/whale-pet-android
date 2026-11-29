package com.dsh.whalepet;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 状态来源：
 * 1) 引擎里的 local-whale-state 插件 → http://127.0.0.1:8777/state
 * 2) 备用：/sdcard/Android/data/com.dsh.whalepet/files/whale-state.json
 *
 * 引擎没开、或者插件没装，两边都拿不到，就当作闲着。
 */
public final class StateClient {
    /** 两个端口都试；8777 只认带 "v":2 的新逻辑，老实例跳过。 */
    private static final int[] PORTS = {8777, 8778};
    private static int preferPort = 8777;

    private StateClient() {
    }

    /** 拿不到就返回 null。 */
    public static String fetch() {
        // 两个端口都问，取版本号大的那个（同版本优先 8777，因为它跟着引擎走）
        String best = null;
        int bestVersion = -1;
        for (int port : PORTS) {
            String body = fetchFrom(port);
            if (body == null) continue;
            int version = versionOf(body);
            if (version <= 0) continue;                       // 老逻辑（无 v 字段）
            if (version > bestVersion) {
                bestVersion = version;
                best = body;
                preferPort = port;
            }
        }
        return best;
    }

    private static int versionOf(String body) {
        int at = body.indexOf("\"v\":");
        if (at < 0) return 0;
        int index = at + 4;
        int value = 0;
        boolean any = false;
        while (index < body.length()) {
            char c = body.charAt(index);
            if (c < '0' || c > '9') break;
            value = value * 10 + (c - '0');
            any = true;
            index++;
        }
        return any ? value : 0;
    }

    private static String fetchFrom(int port) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/state").openConnection();
            connection.setConnectTimeout(400);
            connection.setReadTimeout(400);
            connection.setUseCaches(false);
            if (connection.getResponseCode() != 200) return null;
            InputStream input = connection.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int read;
            while ((read = input.read(buffer)) > 0) out.write(buffer, 0, read);
            input.close();
            return out.toString("UTF-8");
        } catch (Exception offline) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public static String readFile(Context context) {
        try {
            File file = new File(context.getExternalFilesDir(null), PetService.STATE_FILE);
            if (!file.isFile()) return null;
            FileInputStream input = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int read;
            while ((read = input.read(buffer)) > 0) out.write(buffer, 0, read);
            input.close();
            return out.toString("UTF-8");
        } catch (Exception error) {
            return null;
        }
    }
}
