package com.dsh.whalepet;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 控制台 + 首次引导。
 *
 * 首次打开走引导：悬浮权限 → 通知 → 键盘识别，三步做完才放出来。
 * 之后进来是控制台：状态、大小、开关、复位，以及作者致谢。
 */
public final class MainActivity extends Activity {
    private static final String PREFS = "whale";
    private static final int BG = Color.parseColor("#0F1218");
    private static final int CARD = Color.parseColor("#181E29");
    private static final int TEXT = Color.parseColor("#EAF0FF");
    private static final int MUTED = Color.parseColor("#8FA0C6");
    private static final int ACCENT = Color.parseColor("#4D6BFE");
    private static final int OK = Color.parseColor("#4ADE80");
    private static final int WARN = Color.parseColor("#F59E0B");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout content;
    private boolean guideMode;
    private TextView statusView;
    private TextView permissionView;
    private boolean stateOnline;
    private long lastOkAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        askNotificationPermission();
        guideMode = !getPreferences().getBoolean("onboarded", false);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 1000L);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(poll);
        super.onPause();
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refreshDynamic();
            handler.postDelayed(this, 1000L);
        }
    };

    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- 渲染

    private void render() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, dp(28), pad, dp(28));
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        if (guideMode) {
            buildGuide();
        } else {
            buildConsole();
        }
    }

    /** 首次引导。 */
    private void buildGuide() {
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.ds_logo);
        logo.setAdjustViewBounds(true);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(dp(96), dp(96));
        logoParams.gravity = Gravity.CENTER_HORIZONTAL;
        logoParams.topMargin = dp(6);
        logoParams.bottomMargin = dp(10);
        content.addView(logo, logoParams);

        TextView title = new TextView(this);
        title.setText("鲸鲸桌宠");
        title.setTextColor(TEXT);
        title.setTextSize(26f);
        title.setGravity(Gravity.CENTER);
        content.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("安卓设备上的 DSH Go 联动桌宠。\n浮在所有 App 之上，盯着 DSH Go 的对话：\n干活时想事情，干完冒气泡，闲着自己游。\n\n先给三个权限，它才能好好工作：");
        subtitle.setTextColor(MUTED);
        subtitle.setTextSize(14f);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(dp(4), 1f);
        subtitle.setPadding(0, dp(10), 0, dp(18));
        content.addView(subtitle);

        content.addView(permissionCard("① 悬浮显示", "不给就看不见它", canOverlay(),
                "去允许", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openOverlaySettings();
                    }
                }));

        content.addView(permissionCard("② 通知提醒", "完工、出错时响一声（可选）", notificationsOk(),
                notificationsOk() ? "已开启" : "去开启", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (Build.VERSION.SDK_INT >= 26) {
                            openNotificationSettings();
                        } else {
                            askNotificationPermission();
                        }
                    }
                }));

        content.addView(permissionCard("③ 键盘识别", "键盘挡住时它会翻肚皮躺平（可选）", accessibilityEnabled(),
                accessibilityEnabled() ? "已开启" : "去开启", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        } catch (Exception error) {
                            toast("打不开无障碍设置");
                        }
                    }
                }));

        Button start = primaryButton("开始使用");
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!canOverlay()) {
                    toast("还差悬浮显示权限，点第 ① 步");
                    return;
                }
                getPreferences().edit().putBoolean("onboarded", true).apply();
                guideMode = false;
                startService(new Intent(MainActivity.this, PetService.class).setAction(PetService.ACTION_SHOW));
                render();
            }
        });
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        startParams.topMargin = dp(18);
        content.addView(start, startParams);

        TextView later = new TextView(this);
        later.setText("先看看控制台");
        later.setTextColor(MUTED);
        later.setTextSize(13f);
        later.setGravity(Gravity.CENTER);
        later.setPadding(0, dp(14), 0, 0);
        later.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                getPreferences().edit().putBoolean("onboarded", true).apply();
                guideMode = false;
                render();
            }
        });
        content.addView(later);

        content.addView(creditsCard());
    }

    /** 控制台。 */
    private void buildConsole() {
        TextView title = new TextView(this);
        title.setText("鲸鲸桌宠");
        title.setTextColor(TEXT);
        title.setTextSize(24f);
        content.addView(title);

        TextView version = new TextView(this);
        version.setText("v" + versionName() + " · 安卓 DSH Go 联动桌宠");
        version.setTextColor(MUTED);
        version.setTextSize(12f);
        version.setPadding(0, dp(4), 0, dp(18));
        content.addView(version);

        // 状态卡
        LinearLayout status = card();
        statusView = new TextView(this);
        statusView.setTextColor(TEXT);
        statusView.setTextSize(14f);
        statusView.setLineSpacing(dp(3), 1f);
        status.addView(statusView);

        permissionView = new TextView(this);
        permissionView.setTextColor(MUTED);
        permissionView.setTextSize(12f);
        permissionView.setPadding(0, dp(8), 0, 0);
        permissionView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                guideMode = true;
                render();
            }
        });
        status.addView(permissionView);
        content.addView(status);

        // 大小
        LinearLayout sizeCard = card();
        final TextView sizeLabel = new TextView(this);
        sizeLabel.setTextColor(TEXT);
        sizeLabel.setTextSize(14f);
        sizeCard.addView(sizeLabel);
        SeekBar bar = new SeekBar(this);
        bar.setMax(143);
        bar.setProgress(Math.max(0, Math.min(143, getPreferences().getInt("sizeDp", 96) - 1)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private long lastSent;

            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int size = progress + 1;
                sizeLabel.setText("大小　" + size + " dp");
                if (!fromUser) return;
                long now = System.currentTimeMillis();
                if (now - lastSent < 80L) return;
                lastSent = now;
                getPreferences().edit().putInt("sizeDp", size).apply();
                sendSize(size);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int size = seekBar.getProgress() + 1;
                getPreferences().edit().putInt("sizeDp", size).apply();
                sendSize(size);
            }
        });
        sizeLabel.setText("大小　" + (bar.getProgress() + 1) + " dp");
        sizeCard.addView(bar);
        content.addView(sizeCard);

        // 开关
        LinearLayout switches = card();
        switches.addView(toggleRow("只在有事时出现", "onlyBusy", false));
        switches.addView(toggleRow("完工提醒（声音 + 震动）", "notify", true));
        switches.addView(toggleRow("键盘弹出时不移动", "imeFreeze", true));
        content.addView(switches);

        // 操作
        LinearLayout actions = card();
        Button run = primaryButton(isRunning() ? "收起来" : "放出来");
        run.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isRunning()) {
                    startService(new Intent(MainActivity.this, PetService.class).setAction(PetService.ACTION_HIDE));
                } else {
                    if (!canOverlay()) {
                        toast("先给悬浮显示权限");
                        guideMode = true;
                        render();
                        return;
                    }
                    startService(new Intent(MainActivity.this, PetService.class).setAction(PetService.ACTION_SHOW));
                }
                handler.postDelayed(poll, 300L);
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        render();
                    }
                }, 400L);
            }
        });
        actions.addView(run);

        Button reset = secondaryButton("复位（一直躺 / 卡住时点我）");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(MainActivity.this, PetService.class).setAction(PetService.ACTION_RESET));
                toast("已复位");
            }
        });
        actions.addView(reset);

        Button guide = secondaryButton("权限与引导");
        guide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                guideMode = true;
                render();
            }
        });
        actions.addView(guide);
        content.addView(actions);

        content.addView(creditsCard());
        refreshDynamic();
    }

    // ---------------------------------------------------------------- 动态刷新

    private void refreshDynamic() {
        if (statusView == null || guideMode) return;
        PetState state = readState();
        String phase;
        if (PetState.WORKING.equals(state.phase)) phase = "正在干活" + suffix(state);
        else if (PetState.WAITING.equals(state.phase)) phase = "等你点确认" + suffix(state);
        else if (PetState.ERROR.equals(state.phase)) phase = "上一轮出错" + suffix(state);
        else if (PetState.DONE.equals(state.phase)) phase = "刚干完一轮" + suffix(state);
        else phase = "闲着";

        boolean onlyBusy = getPreferences().getBoolean("onlyBusy", false);
        String shown;
        if (!isRunning()) shown = "没放出来";
        else if (onlyBusy && PetState.IDLE.equals(state.phase)) shown = "隐身中（只在有事时出现）";
        else shown = "显示中";

        String link = stateOnline
                ? "已连上状态服务（" + ((System.currentTimeMillis() - lastOkAt) / 1000) + " 秒前）"
                : "连不上状态服务 8777/8778";

        statusView.setText("现在　" + phase
                + "\n显示　" + shown
                + "\n引擎　" + link);

        StringBuilder permissions = new StringBuilder();
        permissions.append(canOverlay() ? "悬浮 ✓" : "悬浮 ✗");
        permissions.append("　").append(notificationsOk() ? "通知 ✓" : "通知 ✗");
        permissions.append("　").append(accessibilityEnabled() ? "键盘识别 ✓" : "键盘识别 ✗");
        permissions.append("\n点这里调整权限");
        permissionView.setText(permissions.toString());
    }

    private String suffix(PetState state) {
        String detail = state.detail == null ? "" : state.detail.trim();
        if (detail.isEmpty()) return "";
        return " · " + (detail.length() > 20 ? detail.substring(0, 20) + "…" : detail);
    }

    private PetState readState() {
        String raw = StateClient.fetch();
        if (raw == null) raw = StateClient.readFile(this);
        stateOnline = raw != null;
        if (stateOnline) lastOkAt = System.currentTimeMillis();
        return PetState.parse(raw);
    }

    // ---------------------------------------------------------------- 组件

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(CARD);
        background.setCornerRadius(dp(16));
        card.setBackground(background);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(12);
        card.setLayoutParams(params);
        return card;
    }

    private View permissionCard(String title, String subtitle, boolean done,
                                String action, final View.OnClickListener click) {
        LinearLayout card = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView dot = new TextView(this);
        dot.setText(done ? "●" : "○");
        dot.setTextColor(done ? OK : WARN);
        dot.setTextSize(18f);
        dot.setPadding(0, 0, dp(10), 0);
        row.addView(dot);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(TEXT);
        name.setTextSize(15f);
        texts.addView(name);
        TextView hint = new TextView(this);
        hint.setText(done ? subtitle + "　已就绪" : subtitle);
        hint.setTextColor(done ? OK : MUTED);
        hint.setTextSize(12f);
        hint.setPadding(0, dp(3), 0, 0);
        texts.addView(hint);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 真正的按钮：有底色、有最小点击尺寸，不是一段可点文字
        Button actionButton = new Button(this);
        actionButton.setText(done ? "已就绪" : action);
        actionButton.setAllCaps(false);
        actionButton.setTextSize(13f);
        actionButton.setTextColor(done ? MUTED : Color.WHITE);
        GradientDrawable background = new GradientDrawable();
        background.setColor(done ? Color.parseColor("#2A3242") : ACCENT);
        background.setCornerRadius(dp(10));
        actionButton.setBackground(background);
        actionButton.setPadding(dp(14), 0, dp(14), 0);
        actionButton.setMinWidth(dp(88));
        actionButton.setMinimumWidth(dp(88));
        actionButton.setMinimumHeight(dp(40));
        actionButton.setEnabled(!done);
        if (!done) {
            actionButton.setOnClickListener(click);
            card.setOnClickListener(click);       // 点整张卡片也能进设置
        }
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        buttonParams.leftMargin = dp(10);
        row.addView(actionButton, buttonParams);

        card.removeAllViews();
        card.addView(row);
        return card;
    }

    private View toggleRow(String label, final String key, boolean defaultOn) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(TEXT);
        name.setTextSize(14f);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView value = new TextView(this);
        value.setTextColor(ACCENT);
        value.setTextSize(13f);
        row.addView(value);
        final Runnable paint = new Runnable() {
            @Override
            public void run() {
                boolean on = getPreferences().getBoolean(key, defaultOn);
                value.setText(on ? "开" : "关");
                value.setTextColor(on ? OK : MUTED);
            }
        };
        paint.run();
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = getPreferences().getBoolean(key, defaultOn);
                getPreferences().edit().putBoolean(key, !on).apply();
                paint.run();
            }
        });
        return row;
    }

    private Button primaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        GradientDrawable background = new GradientDrawable();
        background.setColor(ACCENT);
        background.setCornerRadius(dp(12));
        button.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        params.topMargin = dp(6);
        button.setLayoutParams(params);
        return button;
    }

    private Button secondaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(TEXT);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor("#222A38"));
        background.setCornerRadius(dp(12));
        button.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        params.topMargin = dp(8);
        button.setLayoutParams(params);
        return button;
    }

    /** 作者与出处。 */
    private View creditsCard() {
        LinearLayout card = card();
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) card.getLayoutParams();
        params.topMargin = dp(8);

        TextView title = new TextView(this);
        title.setText("出处与作者");
        title.setTextColor(TEXT);
        title.setTextSize(14f);
        title.setPadding(0, 0, 0, dp(8));
        card.addView(title);

        Map<String, String> links = new LinkedHashMap<>();
        links.put("DSH Go 仓库（ccch1mneyyy/dsh-Go）", "https://github.com/ccch1mneyyy/dsh-Go");
        links.put("DSH Go 作者 ccch1mneyyy", "https://space.bilibili.com/39041753");
        links.put("模型作者 猫伊cat", "https://space.bilibili.com/167311");
        links.put("原插件作者 稽子awa", "https://space.bilibili.com/199839784");
        for (Map.Entry<String, String> entry : links.entrySet()) {
            TextView row = new TextView(this);
            row.setText("· " + entry.getKey());
            row.setTextColor(ACCENT);
            row.setTextSize(13f);
            row.setPadding(0, dp(6), 0, dp(6));
            final String url = entry.getValue();
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(url);
                }
            });
            card.addView(row);
        }

        TextView appAuthor = new TextView(this);
        appAuthor.setText("· APP 作者　不要迷恋哥，哥只是一个传说");
        appAuthor.setTextColor(MUTED);
        appAuthor.setTextSize(13f);
        appAuthor.setPadding(0, dp(6), 0, dp(2));
        card.addView(appAuthor);

        TextView note = new TextView(this);
        note.setText("B 站主页为 up 主空间；素材来自原网页插件离线烘焙的逐帧。");
        note.setTextColor(Color.parseColor("#5D6A8A"));
        note.setTextSize(11f);
        note.setPadding(0, dp(6), 0, 0);
        card.addView(note);
        return card;
    }

    // ---------------------------------------------------------------- 工具

    private void sendSize(int size) {
        startService(new Intent(this, PetService.class)
                .setAction(PetService.ACTION_SIZE)
                .putExtra(PetService.EXTRA_SIZE_DP, size));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception error) {
            toast("没有能打开链接的应用");
        }
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception error) {
            toast("打不开悬浮窗设置");
        }
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception error) {
            askNotificationPermission();
        }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    private boolean canOverlay() {
        return Settings.canDrawOverlays(this);
    }

    private boolean notificationsOk() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean accessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/");
    }

    private boolean isRunning() {
        return PetService.running;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception error) {
            return "?";
        }
    }
}
