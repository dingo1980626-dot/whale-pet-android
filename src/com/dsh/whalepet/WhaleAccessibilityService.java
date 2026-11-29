package com.dsh.whalepet;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * 只做一件事：判断键盘在不在。
 *
 * - 见到输入法包名的窗口事件 → 键盘在
 * - 有可编辑控件拿到焦点（正在打字）→ 键盘在
 * - 窗口切到别的 App → 焦点信号清掉
 *
 * 不保存任何文字、不注入事件。
 */
public final class WhaleAccessibilityService extends AccessibilityService {
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ImeWatcher.loadImePackages(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence packageName = event.getPackageName();
        if (packageName == null) return;

        if (ImeWatcher.isIme(packageName)) {
            ImeWatcher.markImeWindow();
            return;
        }

        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            ImeWatcher.markWindowSwitch(packageName);
        }
        // 前台窗口被顶矮：键盘占了底部，这条比等输入法窗口快
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            checkWindowShrunk();
        }
        if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED || type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            // 只看这一下「是不是可编辑控件」，不读内容
            AccessibilityNodeInfo node = event.getSource();
            if (node != null) {
                try {
                    ImeWatcher.markEditableFocus(node.isEditable());
                } catch (Throwable ignored) {
                    // 某些节点不允许查询
                } finally {
                    node.recycle();
                }
            }
        }
    }

    /** 前台窗口的可视高度比屏幕矮一截 → 键盘在上面。 */
    private void checkWindowShrunk() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            root.recycle();
            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm == null) return;
            wm.getDefaultDisplay().getRealMetrics(metrics);
            int screenHeight = metrics.heightPixels;
            int screenWidth = metrics.widthPixels;
            if (screenHeight <= 0 || bounds.height() <= 0) return;
            // 只认「够宽、够矮」的前台窗口，避免把弹窗/分屏/滚动误判成键盘
            if (bounds.width() < screenWidth * 0.7f) return;
            if (bounds.bottom < screenHeight * 0.72f) {
                ImeWatcher.markWindowShrunk();
            } else if (bounds.bottom >= screenHeight * 0.85f) {
                ImeWatcher.markWindowFull();
            }
        } catch (Throwable ignored) {
            // 拿不到就不算
        }
    }

    @Override
    public void onInterrupt() {
        // 不需要
    }
}
