package com.dsh.whalepet;

import android.content.Context;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 输入法可见性的共享状态，由无障碍服务写入、桌宠读取。
 *
 * 两条信号取并集：
 * 1) 见过输入法窗口（包名在已启用输入法列表里）——保留 4 秒
 * 2) 某个可编辑控件拿到了焦点（说明在打字）——直到窗口切走
 *
 * 只记录「有没有」，不保存任何文字内容。
 */
public final class ImeWatcher {
    private static volatile long lastImeWindowAt;
    private static volatile boolean editableFocused;
    private static volatile long editableAt;
    /** 前台 App 的窗口被键盘顶矮了（adjustResize），这是最快的一条信号。 */
    private static volatile long shrunkAt;
    private static volatile Set<String> imePackages = Collections.emptySet();

    private ImeWatcher() {
    }

    public static void loadImePackages(Context context) {
        Set<String> packages = new HashSet<>();
        try {
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            List<InputMethodInfo> list = imm == null ? null : imm.getEnabledInputMethodList();
            if (list != null) {
                for (InputMethodInfo info : list) packages.add(info.getPackageName());
            }
        } catch (Throwable ignored) {
            // 读不到就只靠焦点信号
        }
        imePackages = packages;
    }

    public static boolean isIme(CharSequence packageName) {
        return packageName != null && imePackages.contains(packageName.toString());
    }

    public static void markImeWindow() {
        lastImeWindowAt = SystemClock.elapsedRealtime();
    }

    /** 只有「可编辑控件拿到焦点」才置位；焦点跑到按钮上不代表键盘收了，不清。 */
    public static void markEditableFocus(boolean editable) {
        if (!editable) return;
        editableFocused = true;
        editableAt = SystemClock.elapsedRealtime();
    }

    /** 前台窗口下沿明显抬高 = 键盘占位了。 */
    public static void markWindowShrunk() {
        shrunkAt = SystemClock.elapsedRealtime();
    }

    /** 前台窗口恢复满高 = 键盘收了，立刻清掉。 */
    public static void markWindowFull() {
        shrunkAt = 0L;
    }

    public static void clearEditableFocus() {
        editableFocused = false;
        editableAt = 0L;
    }

    /** 窗口切换：只用来续 IME 窗口信号，不再随手清掉焦点（清了会让状态反复横跳）。 */
    public static void markWindowSwitch(CharSequence packageName) {
        if (isIme(packageName)) {
            markImeWindow();
            return;
        }
        // 切到普通 App 的窗口：键盘基本收起来了
        editableFocused = false;
        editableAt = 0L;
    }

    /** 能「触发」躺下的信号：输入法窗口 / 可编辑焦点。窗口变矮只作辅助，不单独触发。 */
    public static boolean enterSignal() {
        long now = SystemClock.elapsedRealtime();
        boolean windowSeen = lastImeWindowAt != 0L && now - lastImeWindowAt < 3000L;
        boolean focusLive = editableFocused && editableAt != 0L && now - editableAt < 2500L;
        return windowSeen || focusLive;
    }

    /** 能「维持」躺下的信号：再加上前台窗口被顶矮。 */
    public static boolean staySignal() {
        long now = SystemClock.elapsedRealtime();
        boolean shrunk = shrunkAt != 0L && now - shrunkAt < 2000L;
        return enterSignal() || shrunk;
    }

    public static boolean visible() {
        long at = lastImeWindowAt;
        long now = SystemClock.elapsedRealtime();
        boolean windowSeen = at != 0L && now - at < 3000L;
        // 焦点信号 20 秒没被续上就当它失效，避免卡在躺平状态
        boolean focusLive = editableFocused && editableAt != 0L && now - editableAt < 2500L;
        boolean shrunk = shrunkAt != 0L && now - shrunkAt < 2000L;
        return windowSeen || focusLive || shrunk;
    }

    public static String describe() {
        StringBuilder text = new StringBuilder();
        text.append(editableFocused ? "焦点可编辑" : "无编辑焦点");
        text.append(" · 窗口").append(SystemClock.elapsedRealtime() - lastImeWindowAt < 3000L ? "在" : "无");
        text.append(" · 矮").append(SystemClock.elapsedRealtime() - shrunkAt < 2000L ? "是" : "否");
        text.append(" · ").append(imePackages.isEmpty() ? "未读到输入法列表" : imePackages.size() + " 个输入法");
        return text.toString();
    }
}
