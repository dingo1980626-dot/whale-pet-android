package com.dsh.whalepet;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Locale;

/**
 * 桌宠本体。
 *
 * 只有一个权威状态：姿态（POSTURE）。每帧根据「键盘在不在 / 有没有被抓 / 有没有在游 /
 * 闲不闲」算出一个姿态，再按姿态决定位置、旋转、缩放。任何一帧都不会出现
 * 「姿态是躺着、位置却在变」的混合状态——之前的位移残留就是没有这个唯一来源造成的。
 *
 *   躺着（键盘挡着）：整只 180°、位置冻结、帧动画停止、不做呼吸位移
 *   被抓：180°，可拖，抖动量跟拖动速度挂钩
 *   游动：smoothstep 插值 + 弧线
 *   待机：原地轻微呼吸
 */
public final class PetService extends Service implements View.OnTouchListener {
    public static final String ACTION_SHOW = "com.dsh.whalepet.SHOW";
    public static final String ACTION_HIDE = "com.dsh.whalepet.HIDE";
    public static final String ACTION_SIZE = "com.dsh.whalepet.SIZE";
    public static final String ACTION_RESET = "com.dsh.whalepet.RESET";
    public static final String EXTRA_SIZE_DP = "sizeDp";
    public static final String STATE_FILE = "whale-state.json";
    public static final String DSH_PACKAGE = "io.github.ccch1mneyyy.dsh_app";
    private static final String ALERT_CHANNEL = "whale-alert";

    /** 悬浮窗现在是不是挂着，给控制台用。 */
    public static volatile boolean running;
    /** 上一次输入法探测的结果，给控制台显示。 */
    public static volatile String imeProbe = "未探测";

    // ---------------------------------------------------------------- 姿态

    private static final int POSE_IDLE = 0;
    private static final int POSE_SWIM = 1;
    private static final int POSE_LIE = 2;
    private static final int POSE_GRAB = 3;

    // ---------------------------------------------------------------- 常量

    private static final long ANIM_TICK_MS = 40L;
    private static final long STATE_POLL_MS = 700L;
    private static final long LONG_PRESS_MS = 700L;
    private static final long DOUBLE_TAP_MS = 320L;
    private static final long LIE_RELEASE_MS = 300L;      // 键盘信号消失多久后才起身
    private static final long LIE_FAILSAFE_MS = 600_000L;  // 躺太久强制起身
    private static final int[] SIZES_DP = {80, 96, 120, 144};

    // ---------------------------------------------------------------- 运行态

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private SharedPreferences prefs;
    private Frames frames;

    private PetView petView;
    private TextView bubbleView;
    private LinearLayout menuView;
    private WindowManager.LayoutParams menuParams;
    private WindowManager.LayoutParams petParams;
    private WindowManager.LayoutParams bubbleParams;

    private int sizeDp = 96;
    private int screenWidth;
    private int screenHeight;
    private PetState state = PetState.idle();

    /** 现在的姿态，唯一权威。 */
    private int posture = POSE_IDLE;
    /** 键盘是否在挡着（带 1.2 秒释放滞回）。 */
    private boolean keyboardUp;
    private long keyboardSignalAt;
    private long lieSince;
    private int lieEnterCount;
    private int lieLeaveCount;
    /** 起身后到多久才允许再游：翻身没回正之前不许动。 */
    private long moveReadyAt;

    // 位置与运动
    private float posX;
    private float posY;
    private float fromX;
    private float fromY;
    private float toX;
    private float toY;
    private float arc;
    private float sway;
    private int humps = 1;
    private long swimStartAt;
    private long swimDuration;
    private float swimIntensity;
    private float coastVx;
    private float coastVy;
    private long coastUntil;
    private int facing = 1;
    private float facingShown = 1f;
    private float rotationShown;
    private float tiltShown;
    private float bobShown;
    private int swimsSinceRest;
    private long restUntil;
    private boolean preferLeft = true;

    // 动画帧
    private String anim = Frames.IDLE;
    private long frameClockMs;
    private long animFrameMs = 100L;

    // 触摸
    private boolean touching;
    private boolean dragMoved;
    private long downAt;
    private long lastTapAt;
    private float downRawX;
    private float downRawY;
    private float dragStartX;
    private float dragStartY;
    private float lastDragRawX;
    private float dragVx;
    private long lastDragAt;
    private long settleUntil;
    private long grabBubbleAt;

    // 状态轮询
    private Thread stateThread;
    private long fetchOkCount;
    private long fetchFailCount;
    private long lastStateAt;
    private boolean sawWorking;
    private boolean wasOffline;
    private boolean onlyBusyVisible = true;

    // 诊断
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private long lastDiagAt;

    // 计时/节流
    private long lastFramePaintAt;
    private long lastImeCheckAt;
    private long lastMeasureAt;
    private long lastLayoutAt;
    private float lastLayoutX = -1f;
    private float lastLayoutY = -1f;

    // ---------------------------------------------------------------- 生命周期

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        prefs = getSharedPreferences("whale", MODE_PRIVATE);
        sizeDp = clampSize(prefs.getInt("sizeDp", 96));
        ImeWatcher.loadImePackages(this);
        prefs.edit().putBoolean("active", true).apply();
        startInForeground();
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_HIDE.equals(action)) {
            prefs.edit().putBoolean("active", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_RESET.equals(action)) {
            resetPosture();
            return START_STICKY;
        }
        if (ACTION_SIZE.equals(action) && intent != null) {
            int next = clampSize(intent.getIntExtra(EXTRA_SIZE_DP, sizeDp));
            if (next != sizeDp) {
                sizeDp = next;
                prefs.edit().putInt("sizeDp", sizeDp).apply();
                if (petView != null) {
                    applySize();
                    showBubble("大小 " + sizeDp + " dp", 1500L);
                }
            }
            return START_STICKY;
        }
        if (petView == null && !buildPet()) return START_NOT_STICKY;
        return START_STICKY;
    }

    private boolean buildPet() {
        try {
            frames = new Frames(getAssets());
        } catch (Exception error) {
            Toast.makeText(this, "素材读不出来：" + error.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
            return false;
        }
        measureScreen();
        addPet();
        addBubble();
        handler.post(animTick);
        Choreographer.getInstance().postFrameCallback(motionFrame);
        handler.postDelayed(wanderTick, 3000L);
        startStatePolling();
        return true;
    }

    @Override
    public void onDestroy() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(motionFrame);
        handler.removeCallbacksAndMessages(null);
        removeWindow(bubbleView);
        bubbleView = null;
        removeWindow(menuView);
        menuView = null;
        removeWindow(petView);
        petView = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void removeWindow(View view) {
        if (view == null) return;
        try {
            windowManager.removeViewImmediate(view);
        } catch (Exception ignored) {
            // 已经被移除了
        }
    }

    // ---------------------------------------------------------------- 悬浮窗

    private void measureScreen() {
        DisplayMetrics metrics = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(metrics);
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int petSizePx() {
        return dp(sizeDp);
    }

    private static int clampSize(int size) {
        return Math.max(1, Math.min(240, size));
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void addPet() {
        petView = new PetView(this);
        petView.setOnTouchListener(this);
        petView.setFrame(frames.at(anim, 0));

        int size = petSizePx();
        petParams = new WindowManager.LayoutParams(
                size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        petParams.gravity = Gravity.TOP | Gravity.START;
        posX = clampX(prefs.getInt("left", screenWidth - size - dp(8)));
        posY = clampY(prefs.getInt("top", dp(120)));
        petParams.x = Math.round(posX);
        petParams.y = Math.round(posY);
        try {
            windowManager.addView(petView, petParams);
        } catch (Exception error) {
            petView = null;
            Toast.makeText(this, "悬浮窗加不上，检查悬浮显示权限", Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    private void addBubble() {
        bubbleView = new TextView(this);
        bubbleView.setTextColor(Color.parseColor("#23315E"));
        bubbleView.setTextSize(13f);
        bubbleView.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor("#F2F5FF"));
        background.setCornerRadius(dp(14));
        background.setStroke(dp(1), Color.parseColor("#C9D6FF"));
        bubbleView.setBackground(background);
        bubbleView.setVisibility(View.GONE);
        bubbleView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideBubble();
                openDshGo();
            }
        });

        bubbleParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        try {
            windowManager.addView(bubbleView, bubbleParams);
        } catch (Exception error) {
            bubbleView = null;
        }
    }

    private void applySize() {
        if (petView == null) return;
        int size = petSizePx();
        petParams.width = size;
        petParams.height = size;
        posX = clampX(posX);
        posY = clampY(posY);
        petParams.x = Math.round(posX);
        petParams.y = Math.round(posY);
        commitLayout(true);
        prefs.edit().putInt("left", petParams.x).putInt("top", petParams.y).apply();
        if (sizeDp < 16) showBubble("这么小就看不见啦（" + sizeDp + " dp）", 1800L);
        applyVisibility();
    }

    /** 提交窗口位置；throttle 只在动画帧里用。 */
    private void commitLayout(boolean force) {
        if (petView == null) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastLayoutAt < 24L) return;
        if (!force && Math.abs(posX - lastLayoutX) < 0.6f && Math.abs(posY - lastLayoutY) < 0.6f) return;
        lastLayoutAt = now;
        lastLayoutX = posX;
        lastLayoutY = posY;
        petParams.x = Math.round(posX);
        petParams.y = Math.round(posY);
        try {
            windowManager.updateViewLayout(petView, petParams);
        } catch (Exception ignored) {
            // 窗口没了
        }
        if (bubbleView != null && bubbleView.getVisibility() == View.VISIBLE) positionBubble();
    }

    // ---------------------------------------------------------------- 气泡

    private final Runnable hideBubbleRunnable = new Runnable() {
        @Override
        public void run() {
            hideBubble();
        }
    };

    private void showBubble(String text, long keepMs) {
        if (bubbleView == null || keyboardUp) return;
        bubbleView.setText(text);
        bubbleView.setVisibility(View.VISIBLE);
        positionBubble();
        handler.removeCallbacks(hideBubbleRunnable);
        handler.postDelayed(hideBubbleRunnable, keepMs);
    }

    private void hideBubble() {
        handler.removeCallbacks(hideBubbleRunnable);
        if (bubbleView != null) bubbleView.setVisibility(View.GONE);
    }

    private void positionBubble() {
        if (bubbleView == null || petParams == null) return;
        bubbleView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int width = bubbleView.getMeasuredWidth();
        int height = bubbleView.getMeasuredHeight();
        bubbleParams.width = width;
        bubbleParams.height = height;
        bubbleParams.x = clampRange(Math.round(posX) + petSizePx() / 2 - width / 2, 0, Math.max(0, screenWidth - width));
        bubbleParams.y = Math.max(dp(24), Math.round(posY) - height - dp(4));
        try {
            windowManager.updateViewLayout(bubbleView, bubbleParams);
        } catch (Exception ignored) {
            // 窗口没了
        }
    }

    // ---------------------------------------------------------------- 键盘

    private void refreshKeyboardState(long now) {
        if (now - lastImeCheckAt < 100L) return;   // 键盘检测跑快一点，弹出来就立刻躺
        lastImeCheckAt = now;

        boolean byAccessibility = ImeWatcher.visible();
        if (byAccessibility) imeProbe = "acc:on";
        boolean byReflection = reflectionImeShown();
        boolean enter = byAccessibility || byReflection;
        boolean stay = enter || ImeWatcher.staySignal();
        if (enter) keyboardSignalAt = now;

        // 进入靠「强信号」，维持才允许窗口变矮这条辅助信号——避免收起键盘后被误触再翻
        boolean wanted;
        if (!keyboardUp) {
            wanted = prefs.getBoolean("imeFreeze", true) && enter;
        } else {
            wanted = prefs.getBoolean("imeFreeze", true)
                    && (stay || (keyboardSignalAt != 0L && now - keyboardSignalAt < LIE_RELEASE_MS));
        }

        if (wanted) {
            if (lieSince == 0L) lieSince = now;
            if (now - lieSince > LIE_FAILSAFE_MS) {
                wanted = false;       // 信号卡死，强制起身
                lieSince = 0L;
                keyboardSignalAt = 0L;
            }
        } else {
            lieSince = 0L;
        }

        if (wanted == keyboardUp) return;
        keyboardUp = wanted;
        if (wanted) {
            enterLie();
        } else {
            leaveLie();
        }
    }

    private void enterLie() {
        lieEnterCount++;
        logLine("enterLie#" + lieEnterCount);
        posture = POSE_LIE;
        rotationShown = 180f;      // 直接翻过去，避免「翻到一半还在游」的画面
        coastUntil = 0L;
        coastVx = 0f;
        coastVy = 0f;
        swimIntensity = 0f;
        bobShown = 0f;
        settleUntil = 0L;
        handler.removeCallbacks(wanderTick);
        hideBubble();
        play(Frames.IDLE);
        if (System.currentTimeMillis() - grabBubbleAt > 9000L) {
            grabBubbleAt = System.currentTimeMillis();
            bubbleOverride("键盘挡着，我躺平了", 1200L);
        }
    }

    private void leaveLie() {
        lieLeaveCount++;
        logLine("leaveLie#" + lieLeaveCount);
        posture = POSE_IDLE;
        idleBaseY = posY;
        moveReadyAt = SystemClock.uptimeMillis() + 600L;   // 等翻身回正
        applyAnim();
        scheduleWander(1500L);
    }

    /** 键盘态下也要冒气泡（普通 showBubble 会被 keyboardUp 拦掉）。 */
    private void bubbleOverride(String text, long keepMs) {
        if (bubbleView == null) return;
        bubbleView.setText(text);
        bubbleView.setVisibility(View.VISIBLE);
        positionBubble();
        handler.removeCallbacks(hideBubbleRunnable);
        handler.postDelayed(hideBubbleRunnable, keepMs);
    }

    private boolean reflectionImeShown() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) {
            imeProbe = "err:no-imm";
            return false;
        }
        for (String name : new String[] {"getInputMethodWindowVisibleHeight",
                "semGetInputMethodWindowVisibleHeight", "getInputMethodWindowVisibleHeightForUser"}) {
            try {
                Method method = InputMethodManager.class.getDeclaredMethod(name);
                method.setAccessible(true);
                Object value = method.invoke(imm);
                if (value instanceof Integer) {
                    int height = (Integer) value;
                    if (height > 0) {
                        imeProbe = "ok:" + height;
                        return true;
                    }
                    imeProbe = "zero:" + name;
                }
            } catch (NoSuchMethodException missing) {
                continue;
            } catch (Throwable error) {
                imeProbe = "err:" + error.getClass().getSimpleName();
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 动画帧

    private final Runnable animTick = new Runnable() {
        @Override
        public void run() {
            try {
                if (petView != null && posture != POSE_LIE) {
                    frameClockMs += ANIM_TICK_MS;
                    int frameMs = posture == POSE_GRAB ? 52 : (int) animFrameMs;
                    int index = (int) (frameClockMs / Math.max(45, frameMs));
                    petView.setFrame(frames.at(anim, index));
                }
            } catch (Throwable ignored) {
                // 单帧出错不能把整条链弄死
            } finally {
                handler.postDelayed(this, ANIM_TICK_MS);
            }
        }
    };

    private void play(String nextAnim) {
        if (nextAnim.equals(anim)) return;
        anim = nextAnim;
        frameClockMs = 0L;
        animFrameMs = Frames.WALK.equals(nextAnim) ? 70L : 100L;
        if (petView != null) petView.setFrame(frames.at(anim, 0), true);
    }

    private void applyAnim() {
        if (keyboardUp || touching) return;
        if (posture == POSE_SWIM) return;
        String want = state.anim();
        if (PetState.IDLE.equals(state.phase) && shouldSleep()) want = Frames.SLEEP;
        play(want);
    }

    private boolean shouldSleep() {
        return !state.busy() && System.currentTimeMillis() - keyboardSignalAt > 90_000L;
    }

    // ---------------------------------------------------------------- 每帧

    private final Choreographer.FrameCallback motionFrame = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            try {
                long now = frameTimeNanos / 1_000_000L;
                refreshKeyboardState(now);
                boolean hidden = petView == null || petView.getVisibility() != View.VISIBLE;
                boolean still = posture == POSE_LIE || posture == POSE_IDLE;
                if (hidden || (still && now - lastFramePaintAt < 60L)) {
                    return;
                }
                lastFramePaintAt = now;
                stepFrame(now);
            } catch (Throwable ignored) {
                // 任何异常都不能让渲染链断掉
            } finally {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
    };

    private void stepFrame(long now) {
        if (petView == null) return;

        if (now - lastMeasureAt > 1000L) {
            lastMeasureAt = now;
            int width = screenWidth;
            int height = screenHeight;
            measureScreen();
            if (width != screenWidth || height != screenHeight) {
                posX = clampX(posX);
                posY = clampY(posY);
                commitLayout(true);
            }
        }

        // 姿态优先：躺着就什么都不许动
        if (posture == POSE_LIE) {
            renderLie(now);
            return;
        }
        if (posture == POSE_GRAB) {
            renderGrab(now);
            return;
        }
        if (posture == POSE_SWIM) {
            renderSwim(now);
            return;
        }
        renderIdle(now);
    }

    // ---------------------------------------------------------------- 三种渲染

    private void renderLie(long now) {
        float target = 180f;
        rotationShown += (target - rotationShown) * 0.12f;
        facingShown += (facing - facingShown) * 0.2f;
        float shownFacing = Math.abs(facingShown) < 0.05f ? 0.05f * facing : facingShown;
        petView.setRotation(rotationShown);
        petView.setScaleX(shownFacing);
        petView.setScaleY(1f);
        petView.setTranslationX(0f);
        petView.setTranslationY(0f);
        petView.setAlpha(1f);
        // 位置完全不动，连呼吸位移都不做
        commitLayout(false);
    }

    private void renderGrab(long now) {
        float speed = Math.min(1f, Math.abs(dragVx) / dp(1200));
        facing = dragVx > dp(40) ? 1 : (dragVx < -dp(40) ? -1 : facing);
        float struggle = Math.max(0.6f, Math.min(1f, 0.6f + (Math.abs(dragVx) - dp(60)) / dp(600)));
        float shake = (float) Math.sin(now / 1000f * Math.PI * 2 * 8.5) * struggle;
        float breath = (float) Math.sin(now / 1000f * Math.PI * 2 * 0.45 * (1f - struggle));

        rotationShown = 180f + Math.max(-12f, Math.min(12f, -dragVx / dp(1400) * 10f)) + shake * 5f;
        float shownFacing = Math.abs(facingShown) < 0.05f ? 0.05f * facing : facingShown;
        petView.setRotation(rotationShown);
        petView.setScaleX(shownFacing * (1f - 0.03f * speed - 0.015f * Math.abs(shake)));
        petView.setScaleY(1f + 0.05f * speed + 0.035f * Math.abs(shake) + 0.02f * breath);
        petView.setTranslationX(shake * dp(1.6f));
        petView.setTranslationY(-dp(1.2f) * Math.abs(shake));
        petView.setAlpha(1f);
        commitLayout(false);
    }

    private void renderSwim(long now) {
        float target = 1f;
        swimIntensity += (target - swimIntensity) * 0.12f;

        float t = swimDuration <= 0 ? 1f : Math.min(1f, (now - swimStartAt) / (float) swimDuration);
        float eased = t * t * (3f - 2f * t);
        double wave = Math.sin(Math.PI * t * humps);
        posX = fromX + (toX - fromX) * eased + (float) wave * sway;
        posY = fromY + (toY - fromY) * eased + (float) wave * arc;
        posY = clampRange(Math.round(posY), dp(24), Math.max(dp(24), screenHeight - petSizePx() - dp(24)));

        float dy = posY - lastLayoutY;
        float rawTilt = Math.max(-9f, Math.min(9f, -dy * 1.2f)) * swimIntensity;
        tiltShown += (rawTilt - tiltShown) * 0.12f;
        facingShown += (facing - facingShown) * 0.22f;
        float shownFacing = Math.abs(facingShown) < 0.05f ? 0.05f * facing : facingShown;
        rotationShown += ((tiltShown + 0f) - rotationShown) * 0.2f;

        petView.setRotation(rotationShown);
        petView.setScaleX(shownFacing);
        petView.setScaleY(1f);
        petView.setTranslationX(0f);
        petView.setTranslationY(0f);
        petView.setAlpha(1f);
        commitLayout(false);

        if (t >= 1f) {
            posture = POSE_IDLE;
            idleBaseY = posY;
            coastVx = (posX - lastLayoutX) * 0.6f;
            coastVy = (posY - lastLayoutY) * 0.6f;
            coastUntil = now + 220L;
            swimsSinceRest++;
            applyAnim();
        }
    }

    private void renderIdle(long now) {
        swimIntensity += (0f - swimIntensity) * 0.09f;
        if (swimIntensity < 0.01f) swimIntensity = 0f;

        if (now < coastUntil) {
            posX = clampX(posX + coastVx);
            posY = clampY(posY + coastVy);
            coastVx *= 0.90f;
            coastVy *= 0.90f;
        }

        float phase = (now % 100000L) / 1000f;
        float bob = (float) Math.sin(phase * Math.PI * 2 * 0.45) * dp(1.6f);
        bobShown += (bob - bobShown) * 0.3f;
        if (idleBaseY == 0f) idleBaseY = posY;
        posY = clampY(idleBaseY + bobShown);

        facingShown += (facing - facingShown) * 0.22f;
        float shownFacing = Math.abs(facingShown) < 0.05f ? 0.05f * facing : facingShown;
        float idleTilt = (float) Math.sin(phase * Math.PI * 2 * 0.45 + 1.1) * 1.1f;
        tiltShown += (idleTilt - tiltShown) * 0.15f;
        // 还翻着的时候拉回来要快（约 0.2 秒），回正后按正常节奏微摆
        float backSpeed = Math.abs(rotationShown) > 45f ? 0.42f : 0.18f;
        rotationShown += (tiltShown - rotationShown) * backSpeed;
        if (Math.abs(rotationShown) < 0.5f && Math.abs(tiltShown) < 0.5f) rotationShown = tiltShown;

        petView.setRotation(rotationShown);
        petView.setScaleX(shownFacing);
        float settle = 1f;
        if (now < settleUntil) settle = 1f - 0.07f * (float) Math.sin((settleUntil - now) / 70.0);
        petView.setScaleY(settle);
        petView.setTranslationX(0f);
        petView.setTranslationY(0f);

        float edgeGap = Math.min(posX, screenWidth - petSizePx() - posX);
        float targetAlpha = edgeGap < dp(24) ? 0.45f : 1f;
        petView.setAlpha(petView.getAlpha() + (targetAlpha - petView.getAlpha()) * 0.18f);
        commitLayout(false);
    }

    private float lastBobY;
    /** 待机时的基准 y：呼吸只是在这个基准上浮动，不再逐帧累加。 */
    private float idleBaseY;

    // ---------------------------------------------------------------- 巡游

    private final Runnable wanderTick = new Runnable() {
        @Override
        public void run() {
            try {
                if (keyboardUp || touching || state.busy()) {
                    // 键盘挡着/正被摸/在干活：不游
                } else if (SystemClock.uptimeMillis() < restUntil) {
                    // 歇会儿
                } else if (swimsSinceRest >= 2) {
                    swimsSinceRest = 0;
                    restUntil = SystemClock.uptimeMillis() + 14_000L + (long) (Math.random() * 12_000L);
                } else {
                    startWander();
                }
            } catch (Throwable ignored) {
                // 巡游出错不影响后续
            } finally {
                scheduleWander(8000L + (long) (Math.random() * 7000L));
            }
        }
    };

    private void scheduleWander(long delayMs) {
        handler.removeCallbacks(wanderTick);
        if (!keyboardUp) handler.postDelayed(wanderTick, delayMs);
    }

    private void startWander() {
        if (petView == null || posture == POSE_LIE || posture == POSE_GRAB) return;
        int maxX = Math.max(1, screenWidth - petSizePx());
        int minY = dp(72);
        int maxY = Math.max(minY + 1, (int) (screenHeight * 0.58f));
        boolean left = preferLeft;
        preferLeft = !preferLeft;
        float edge = left ? dp(8) + (float) (Math.random() * dp(26))
                : maxX - dp(8) - (float) (Math.random() * dp(26));
        int y = minY + (int) (Math.random() * Math.max(1, maxY - minY));
        swimTo(edge, y);
    }

    private void swimTo(float x, float y) {
        if (petView == null) return;
        if (frozen()) return;      // 键盘/被抓/刚起身还没翻回来，都不许动
        float targetX = clampX(x);
        float targetY = clampY(y);
        float distance = (float) Math.hypot(targetX - posX, targetY - posY);
        if (distance < dp(12)) return;

        facing = targetX >= posX ? 1 : -1;
        fromX = posX;
        fromY = posY;
        toX = targetX;
        toY = targetY;
        humps = Math.max(1, Math.min(2, Math.round(distance / dp(260))));
        float wantArc = (float) (Math.random() * 0.7 + 0.85) * dp(22) * Math.min(1.35f, 0.55f + distance / dp(520));
        float roomUp = (Math.min(fromY, toY) - dp(24)) * 0.9f;
        float roomDown = (screenHeight - petSizePx() - dp(24) - Math.max(fromY, toY)) * 0.9f;
        arc = Math.min(wantArc, Math.max(dp(6), Math.min(roomUp, roomDown))) * (Math.random() < 0.5 ? 1 : -1);
        sway = dp(5) * (float) (Math.random() * 0.6 + 0.7) * (Math.random() < 0.5 ? 1 : -1);
        swimDuration = Math.max(650L, Math.min(2600L, (long) (distance / dp(150) * 1000L)));
        swimStartAt = SystemClock.uptimeMillis();
        posture = POSE_SWIM;
        play(Frames.WALK);
    }

    private int clampX(float x) {
        return clampRange(Math.round(x), 0, Math.max(0, screenWidth - petSizePx()));
    }

    private int clampY(float y) {
        return clampRange(Math.round(y), dp(24), Math.max(dp(24), screenHeight - petSizePx() - dp(24)));
    }

    private static int clampRange(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    // ---------------------------------------------------------------- 触摸

    @Override
    public boolean onTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                hideMenu();
                touching = true;
                dragMoved = false;
                posture = POSE_GRAB;
                rotationShown = 180f;
                downAt = System.currentTimeMillis();
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                dragStartX = posX;
                dragStartY = posY;
                lastDragRawX = downRawX;
                lastDragAt = downAt;
                dragVx = 0f;
                handler.removeCallbacks(wanderTick);
                handler.postDelayed(longPress, LONG_PRESS_MS);
                if (System.currentTimeMillis() - grabBubbleAt > 3000L) {
                    grabBubbleAt = System.currentTimeMillis();
                    say(keyboardUp ? "躺着也能被拖走" : grabbedLine(), 1200L);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragMoved && Math.hypot(dx, dy) > dp(6)) {
                    dragMoved = true;
                    handler.removeCallbacks(longPress);
                }
                if (dragMoved) {
                    long now = System.currentTimeMillis();
                    long dt = Math.max(1L, now - lastDragAt);
                    dragVx = (event.getRawX() - lastDragRawX) / dt * 1000f;
                    lastDragRawX = event.getRawX();
                    lastDragAt = now;
                    posX += (clampX(dragStartX + dx) - posX) * 0.6f;
                    posY += (clampY(dragStartY + dy) - posY) * 0.6f;
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touching = false;
                handler.removeCallbacks(longPress);
                prefs.edit().putInt("left", Math.round(posX)).putInt("top", Math.round(posY)).apply();
                if (keyboardUp || posture == POSE_LIE) {
                    // 躺着被拖完：就地躺好，不滑行、不改基准、不开 DSH Go
                    boolean tapped = !dragMoved;
                    dropBackToLie();
                    long lieNow = System.currentTimeMillis();
                    if (tapped && lieNow - downAt < LONG_PRESS_MS) {
                        if (lieNow - lastTapAt < DOUBLE_TAP_MS) {
                            lastTapAt = 0L;
                            handler.removeCallbacks(singleTap);
                            cycleSize();
                            say("大小 " + sizeDp + " dp", 1200L);
                        } else {
                            lastTapAt = 0L;
                            say("我躺平着呢，别戳", 1500L);
                        }
                    }
                    return true;
                }
                if (dragMoved) {
                    posture = POSE_IDLE;
                    idleBaseY = posY;
                    rotationShown = 0f;      // 放下就翻回来
                    coastVx = Math.max(-dp(10), Math.min(dp(10), dragVx / 120f));
                    coastVy = 0f;
                    coastUntil = System.currentTimeMillis() + 200L;
                    settleUntil = System.currentTimeMillis() + 420L;
                    applyAnim();
                    scheduleWander(3500L);
                    return true;
                }
                posture = POSE_IDLE;
                rotationShown = 0f;
                long now = System.currentTimeMillis();
                if (now - downAt >= LONG_PRESS_MS) return true;
                if (now - lastTapAt < DOUBLE_TAP_MS) {
                    lastTapAt = 0L;
                    handler.removeCallbacks(singleTap);
                    cycleSize();
                } else {
                    lastTapAt = now;
                    handler.postDelayed(singleTap, DOUBLE_TAP_MS);
                }
                return true;
            default:
                return false;
        }
    }

    private String grabbedLine() {
        String[] lines = {"呀，被抓起来了", "轻点捏…", "放我下来", "这段我正看着呢"};
        return lines[(int) (Math.random() * lines.length)];
    }

    /** 键盘态被拖完：立刻翻回肚皮朝天，位置就地定住。 */
    private void dropBackToLie() {
        posture = POSE_LIE;
        rotationShown = 180f;
        coastUntil = 0L;
        coastVx = 0f;
        coastVy = 0f;
        swimIntensity = 0f;
        bobShown = 0f;
        settleUntil = 0L;
        handler.removeCallbacks(wanderTick);
        if (petView != null) {
            petView.setRotation(180f);
            petView.setTranslationX(0f);
            petView.setTranslationY(0f);
            petView.setScaleY(1f);
            commitLayout(true);
        }
        play(Frames.IDLE);
    }

    /** 气泡：键盘挡着的时走 override 通道，否则普通气泡会被吞。 */
    private void say(String text, long keepMs) {
        if (keyboardUp) {
            bubbleOverride(text, keepMs);
        } else {
            showBubble(text, keepMs);
        }
    }

    private final Runnable longPress = new Runnable() {
        @Override
        public void run() {
            if (touching && !dragMoved) {
                if (keyboardUp) {
                    dropBackToLie();      // 躺着长按：别被拽起来，保持肚皮朝天
                } else {
                    posture = POSE_IDLE;
                    rotationShown = 0f;
                }
                hideBubble();
                showMenu();
            }
        }
    };

    private final Runnable singleTap = new Runnable() {
        @Override
        public void run() {
            if (lastTapAt == 0L) return;
            lastTapAt = 0L;
            showBubble(statusLine(), 3000L);
            openDshGo();
        }
    };

    private String statusLine() {
        if (PetState.WORKING.equals(state.phase)) return "正在干活 · " + clip(state.detail, 8);
        if (PetState.WAITING.equals(state.phase)) return "等你点确认";
        if (PetState.ERROR.equals(state.phase)) return "刚才出错了";
        if (PetState.DONE.equals(state.phase)) return "刚干完一轮";
        return "闲着，陪你待会儿";
    }

    private void cycleSize() {
        int next = SIZES_DP[0];
        for (int i = 0; i < SIZES_DP.length; i++) {
            if (SIZES_DP[i] == sizeDp) {
                next = SIZES_DP[(i + 1) % SIZES_DP.length];
                break;
            }
        }
        sizeDp = next;
        prefs.edit().putInt("sizeDp", sizeDp).apply();
        applySize();
        showBubble("大小 " + sizeDp + " dp", 1500L);
    }

    // ---------------------------------------------------------------- 菜单

    private View menuRow(String label, View.OnClickListener action) {
        TextView row = new TextView(this);
        row.setText(label);
        row.setTextColor(Color.parseColor("#EAF0FF"));
        row.setTextSize(14f);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        row.setOnClickListener(action);
        row.setBackgroundColor(Color.parseColor("#1B2233"));
        return row;
    }

    private void showMenu() {
        if (petView == null) return;
        hideMenu();

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor("#E61B2233"));
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), Color.parseColor("#3A4560"));
        column.setBackground(background);
        column.setPadding(dp(6), dp(6), dp(6), dp(6));

        TextView header = new TextView(this);
        String stats = "今天 " + state.todayRuns + " 轮";
        if (state.todayLongestMs > 0) stats += " · 最长 " + shortDuration(state.todayLongestMs);
        if (state.todayErrors > 0) stats += " · 出错 " + state.todayErrors;
        header.setText(stats);
        header.setTextColor(Color.parseColor("#8FA0C6"));
        header.setTextSize(12f);
        header.setPadding(dp(14), dp(8), dp(14), dp(8));
        column.addView(header);

        column.addView(menuRow("打开 DSH Go", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideMenu();
                openDshGo();
            }
        }));

        final TextView sizeLabel = new TextView(this);
        sizeLabel.setText("大小 " + sizeDp + " dp");
        sizeLabel.setTextColor(Color.parseColor("#8FA0C6"));
        sizeLabel.setTextSize(12f);
        sizeLabel.setPadding(dp(14), dp(10), dp(14), 0);
        column.addView(sizeLabel);
        SeekBar bar = new SeekBar(this);
        bar.setMax(143);
        bar.setProgress(Math.max(0, Math.min(143, sizeDp - 1)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                sizeDp = progress + 1;
                sizeLabel.setText("大小 " + sizeDp + " dp");
                prefs.edit().putInt("sizeDp", sizeDp).apply();
                applySize();
                handler.removeCallbacks(hideMenuRunnable);
                handler.postDelayed(hideMenuRunnable, 9000L);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                handler.removeCallbacks(hideMenuRunnable);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                handler.postDelayed(hideMenuRunnable, 4000L);
            }
        });
        column.addView(bar, new LinearLayout.LayoutParams(dp(210), LinearLayout.LayoutParams.WRAP_CONTENT));

        boolean onlyBusy = prefs.getBoolean("onlyBusy", false);
        column.addView(menuRow(onlyBusy ? "只在有事时出现：开" : "只在有事时出现：关", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean now = prefs.getBoolean("onlyBusy", false);
                prefs.edit().putBoolean("onlyBusy", !now).apply();
                hideMenu();
                applyVisibility();
                showBubble(!now ? "以后只在有事时冒头" : "平时也会在", 1800L);
            }
        }));

        column.addView(menuRow("复位（卡住时用）", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideMenu();
                resetPosture();
                showBubble("复位好了", 1500L);
            }
        }));

        column.addView(menuRow("收起", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideMenu();
                prefs.edit().putBoolean("active", false).apply();
                stopSelf();
            }
        }));

        menuView = column;
        menuParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        menuParams.gravity = Gravity.TOP | Gravity.START;
        column.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int width = column.getMeasuredWidth();
        int height = column.getMeasuredHeight();
        menuParams.x = clampRange(Math.round(posX) + petSizePx() / 2 - width / 2, dp(8), Math.max(dp(8), screenWidth - width - dp(8)));
        menuParams.y = Math.max(dp(24), Math.round(posY) - height - dp(6));
        column.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    hideMenu();
                    return true;
                }
                return false;
            }
        });
        try {
            windowManager.addView(menuView, menuParams);
            handler.postDelayed(hideMenuRunnable, 9000L);
        } catch (Exception error) {
            menuView = null;
        }
    }

    private final Runnable hideMenuRunnable = new Runnable() {
        @Override
        public void run() {
            hideMenu();
        }
    };

    private void hideMenu() {
        handler.removeCallbacks(hideMenuRunnable);
        removeWindow(menuView);
        menuView = null;
    }

    // ---------------------------------------------------------------- 状态

    private void startStatePolling() {
        if (stateThread != null && stateThread.isAlive()) return;
        stateThread = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean initial = true;
                while (running) {
                    final String raw = StateClient.fetch();
                    final boolean first = initial;
                    initial = false;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (petView != null) applyState(raw, first);
                        }
                    });
                    try {
                        Thread.sleep(STATE_POLL_MS);
                    } catch (InterruptedException stop) {
                        return;
                    }
                }
            }
        }, "whale-state");
        stateThread.setDaemon(true);
        stateThread.start();
    }

    private void applyState(String raw, boolean initial) {
        String resolved = raw != null ? raw : StateClient.readFile(this);
        if (resolved == null) {
            fetchFailCount++;
            if (!wasOffline && !initial) showBubble("连不上引擎，先去自己游一圈", 3000L);
            wasOffline = true;
            if (lastStateAt != 0L && System.currentTimeMillis() - lastStateAt > 8000L) {
                state = PetState.idle();
                applyAnim();
            }
            logLine("fail held=" + state.phase);
            return;
        }
        wasOffline = false;
        lastStateAt = System.currentTimeMillis();
        fetchOkCount++;

        PetState next = PetState.parse(resolved);
        if (PetState.WORKING.equals(next.phase)) {
            sawWorking = true;
        } else if (PetState.IDLE.equals(next.phase)) {
            sawWorking = false;
        }
        PetState previous = state;
        state = next;
        applyVisibility();
        applyAnim();
        logLine("ok phase=" + next.phase + " anim=" + anim + " pose=" + posture
                + " kb=" + keyboardUp + " size=" + sizeDp
                + " x=" + Math.round(posX) + " y=" + Math.round(posY)
                + " acc=" + ImeWatcher.describe()
                + (next.detail.isEmpty() ? "" : " detail=" + next.detail));
        if (initial) return;
        if (previous.phase.equals(next.phase)) return;
        onPhaseChanged(previous.phase, next.phase, next);
    }

    private void onPhaseChanged(String from, String to, PetState next) {
        if (keyboardUp) return;
        if (PetState.WORKING.equals(to)) {
            showBubble(text("在干活…", next), 5000L);
            moveTo(getIntentSpot(), dp(110));
        } else if (PetState.WAITING.equals(to)) {
            showBubble(text("等你点确认", next), 12000L);
            alert("鲸鲸：等你点确认", next.title.isEmpty() ? "有一件事需要你点一下" : next.title);
            moveTo(screenWidth * 0.62f, screenHeight * 0.74f);
        } else if (PetState.DONE.equals(to)) {
            if (!sawWorking) return;
            showBubble(next.turnMs > 0 ? "干完了 ✓ " + shortDuration(next.turnMs) : "干完了 ✓", 6000L);
            alert("鲸鲸：干完了 ✓", next.title.isEmpty() ? "这一轮跑完了，回去看看" : next.title);
            moveTo(getIntentSpot(), dp(96));
        } else if (PetState.ERROR.equals(to)) {
            showBubble("出错了，去看看", 9000L);
            alert("鲸鲸：出错了", next.title.isEmpty() ? "这一轮报错了，回去看看" : next.title);
            moveTo(screenWidth - petSizePx() - dp(8), dp(96));
        } else {
            scheduleWander(2200L);
        }
    }

    private float getIntentSpot() {
        return posX > screenWidth / 2f ? dp(8) : screenWidth - petSizePx() - dp(8);
    }

    private void moveTo(float x, float y) {
        if (frozen()) return;
        swimTo(x, y);
    }

    private boolean frozen() {
        return keyboardUp || posture == POSE_LIE || posture == POSE_GRAB
                || SystemClock.uptimeMillis() < moveReadyAt
                || Math.abs(rotationShown - 180f) < 160f;   // 还翻着就别动（只剩 20° 以内才放行）
    }

    private void applyVisibility() {
        if (petView == null) return;
        boolean onlyBusy = prefs.getBoolean("onlyBusy", false);
        boolean show = !onlyBusy || !PetState.IDLE.equals(state.phase);
        petView.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (onlyBusyVisible != show) {
            onlyBusyVisible = show;
            if (!show) {
                hideBubble();
                hideMenu();
            }
        }
    }

    private void resetPosture() {
        keyboardUp = false;
        keyboardSignalAt = 0L;
        lieSince = 0L;
        posture = POSE_IDLE;
        rotationShown = 0f;
        tiltShown = 0f;
        swimIntensity = 0f;
        coastUntil = 0L;
        bobShown = 0f;
        lastBobY = 0f;
        posX = clampX(posX);
        posY = clampY(posY);
        idleBaseY = posY;
        commitLayout(true);
        applyAnim();
        scheduleWander(1500L);
    }

    private String text(String prefix, PetState next) {
        String detail = next.detail == null ? "" : next.detail.trim();
        String title = next.title == null ? "" : next.title.trim();
        StringBuilder line = new StringBuilder(prefix);
        if (!detail.isEmpty()) line.append(" · ").append(clip(detail, 10));
        if (!title.isEmpty()) line.append(" 《").append(clip(title, 12)).append("》");
        return line.toString();
    }

    private String clip(String text, int limit) {
        if (text == null) return "";
        return text.length() <= limit ? text : text.substring(0, limit) + "…";
    }

    private String shortDuration(long millis) {
        long seconds = millis / 1000L;
        if (seconds < 60) return seconds + " 秒";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " 分";
        return (minutes / 60) + " 小时 " + (minutes % 60) + " 分";
    }

    // ---------------------------------------------------------------- 诊断

    private void logLine(String line) {
        try {
            String stamp = new java.text.SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new java.util.Date());
            history.addLast(stamp + " " + line);
            while (history.size() > 60) history.removeFirst();
            long now = System.currentTimeMillis();
            if (now - lastDiagAt < 3000L) return;
            lastDiagAt = now;
            final StringBuilder text = new StringBuilder();
            text.append("version=").append(versionName())
                .append(" pollsOk=").append(fetchOkCount)
                .append(" pollsFail=").append(fetchFailCount).append('\n');
            text.append("-- 最近 60 次轮询 --\n");
            for (String item : history) text.append(item).append('\n');
            final Context context = getApplicationContext();
            final String body = text.toString();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Diag.write(context, body);     // 磁盘操作放后台，别卡主线程
                }
            }, "whale-diag").start();
        } catch (Throwable ignored) {
            // 诊断失败无所谓
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception error) {
            return "?";
        }
    }

    // ---------------------------------------------------------------- 通知

    private void alert(String title, String text) {
        if (!prefs.getBoolean("notify", true)) return;
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (prefs.getBoolean("quiet", true) && (hour >= 22 || hour < 8)) return;
        try {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent tap = PendingIntent.getActivity(this, 2, open,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, ALERT_CHANNEL)
                    : new Notification.Builder(this);
            builder.setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setAutoCancel(true)
                    .setContentIntent(tap);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) builder.setDefaults(Notification.DEFAULT_ALL);
            manager.notify(2, builder.build());
        } catch (Exception ignored) {
            // 没通知权限就只冒气泡
        }
    }

    private void openDshGo() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(DSH_PACKAGE);
        if (intent == null) {
            Toast.makeText(this, "找不到 DSH Go", Toast.LENGTH_SHORT).show();
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private void startInForeground() {
        String channelId = "whale-pet";
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(channelId, "鲸鲸桌宠", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
            NotificationChannel alert = new NotificationChannel(ALERT_CHANNEL, "鲸鲸完工提醒", NotificationManager.IMPORTANCE_HIGH);
            alert.enableVibration(true);
            alert.setShowBadge(true);
            manager.createNotificationChannel(alert);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        Intent stop = new Intent(this, PetService.class).setAction(ACTION_HIDE);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stop,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        builder.setContentTitle("鲸鲸在陪你")
                .setContentText("点一下鲸鲸能回 DSH Go，长按出菜单")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentIntent(content)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "收起", stopPending).build());
        startForeground(1, builder.build());
    }
}
