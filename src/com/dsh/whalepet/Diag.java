package com.dsh.whalepet;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把桌宠自己的运行状况写到 Download/DSH-Go/whale-diag.txt。
 *
 * 先查有没有同名条目，有就覆盖内容（以前是每次新建，攒出一堆 "whale-diag (n).txt"）。
 */
public final class Diag {
    private static final String NAME = "whale-diag.txt";
    private static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/DSH-Go";
    private static Uri cached;
    private static long lastWriteAt;

    private Diag() {
    }

    public static void write(Context context, String text) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        long now = System.currentTimeMillis();
        if (now - lastWriteAt < 4000L) return;
        lastWriteAt = now;
        String body = "at=" + new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.CHINA).format(new Date(now))
                + "\n" + text + "\n";
        try {
            Uri uri = cached != null ? cached : find(context);
            if (uri == null) uri = insert(context);
            if (uri == null) return;
            if (!writeTo(context, uri, body)) {
                cached = null;
                Uri fresh = insert(context);
                if (fresh == null) return;
                if (!writeTo(context, fresh, body)) return;
                cached = fresh;
                return;
            }
            cached = uri;
        } catch (Exception error) {
            cached = null;
        }
    }

    private static Uri find(Context context) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[] {MediaStore.Downloads._ID},
                    MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + " LIKE ?",
                    new String[] {NAME, FOLDER + "%"},
                    MediaStore.Downloads._ID + " DESC");
            if (cursor != null && cursor.moveToFirst()) {
                long id = cursor.getLong(0);
                return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
            }
        } catch (Exception ignored) {
            // 查不到就当没有
        } finally {
            if (cursor != null) cursor.close();
        }
        return null;
    }

    private static Uri insert(Context context) {
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, NAME);
            values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            values.put(MediaStore.Downloads.RELATIVE_PATH, FOLDER);
            return context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        } catch (Exception error) {
            return null;
        }
    }

    private static boolean writeTo(Context context, Uri uri, String body) {
        OutputStream out = null;
        try {
            out = context.getContentResolver().openOutputStream(uri, "wt");
            if (out == null) return false;
            out.write(body.getBytes("UTF-8"));
            return true;
        } catch (Exception error) {
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                    // 关不上也没关系
                }
            }
        }
    }
}
