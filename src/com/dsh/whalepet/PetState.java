package com.dsh.whalepet;

import org.json.JSONObject;

/**
 * 引擎侧写过来的对话状态。
 *
 * 文件：/sdcard/Android/data/com.dsh.whalepet/files/whale-state.json
 * 结构：{"phase":"idle|working|waiting|done|error","title":"…","detail":"…","at":秒}
 *
 * 兼容旧格式 {"busy":true,"doneAt":秒}。
 */
public final class PetState {
    public static final String IDLE = "idle";
    public static final String WORKING = "working";
    public static final String WAITING = "waiting";
    public static final String DONE = "done";
    public static final String ERROR = "error";

    public final String phase;
    public final String title;
    public final String detail;
    public final long at;
    /** 这一轮已经跑了多久（没在跑就是上一轮的时长），毫秒。 */
    public final long turnMs;
    public final int todayRuns;
    public final int todayErrors;
    public final long todayLongestMs;

    private PetState(String phase, String title, String detail, long at,
                     long turnMs, int todayRuns, int todayErrors, long todayLongestMs) {
        this.phase = phase;
        this.title = title;
        this.detail = detail;
        this.at = at;
        this.turnMs = turnMs;
        this.todayRuns = todayRuns;
        this.todayErrors = todayErrors;
        this.todayLongestMs = todayLongestMs;
    }

    public static PetState idle() {
        return new PetState(IDLE, "", "", 0L, 0L, 0, 0, 0L);
    }

    public static PetState parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) return idle();
        try {
            JSONObject json = new JSONObject(raw);
            String phase = json.optString("phase", "");
            String title = json.optString("title", "");
            String detail = json.optString("detail", "");
            long at = (long) (json.optDouble("at", 0d) * 1000d);
            if (phase.isEmpty()) {
                boolean busy = json.optBoolean("busy", false);
                double doneAt = json.optDouble("doneAt", 0d);
                phase = busy ? WORKING : (doneAt > 0d ? DONE : IDLE);
                at = (long) (doneAt * 1000d);
            }
            if (!IDLE.equals(phase) && !WORKING.equals(phase) && !WAITING.equals(phase)
                    && !DONE.equals(phase) && !ERROR.equals(phase)) {
                phase = IDLE;
            }
            long turnMs = (long) json.optDouble("turnMs", 0d);
            JSONObject today = json.optJSONObject("today");
            int runs = today == null ? 0 : today.optInt("runs", 0);
            int errors = today == null ? 0 : today.optInt("errors", 0);
            long longest = today == null ? 0L : (long) today.optDouble("longestMs", 0d);
            return new PetState(phase, title, detail, at, turnMs, runs, errors, longest);
        } catch (Exception ignored) {
            return idle();
        }
    }

    /** 只看阶段和文案；时间戳每秒都在变，不能算「状态变了」。 */
    public boolean sameAs(PetState other) {
        return other != null && phase.equals(other.phase)
                && title.equals(other.title) && detail.equals(other.detail);
    }

    /** 该状态下鲸鲸做什么动作。 */
    public String anim() {
        if (WORKING.equals(phase) || WAITING.equals(phase)) return Frames.THINKING;
        if (ERROR.equals(phase) || DONE.equals(phase)) return Frames.IDLE;
        return Frames.IDLE;
    }

    public boolean busy() {
        return WORKING.equals(phase) || WAITING.equals(phase);
    }
}
