package com.takegai.jump.jd;

/**
 * 一次"自动点按"会话的状态：什么时候开始、走到第几步、什么时候必须停。
 *
 * <p>只在用户点了「去京东身份码」之后有效，最长 45 秒；走到最后一步立即失效。
 * 服务里所有动作都先问这里，避免无障碍服务在没有任务时空转。</p>
 */
public final class NavSession {

    /** 依次要点的文字，每一步可以有多个备选（命中任意一个即可） */
    static final String[][] STEPS = {
            {"我的"},
            // 「京东快递」在「我的」页是入口、"京东服务"页是顶部标签，点哪个都进入同一处
            {"京东快递"},
            {"学生专享"},
            {"取件身份码"}
    };

    private static volatile long deadline = 0L;
    private static volatile int step = 0;

    private NavSession() {
    }

    public static void start() {
        step = 0;
        deadline = System.currentTimeMillis() + 60000L;
    }

    public static void stop() {
        deadline = 0L;
        step = 0;
    }

    public static boolean isActive() {
        return deadline > 0L && System.currentTimeMillis() < deadline;
    }

    public static int step() {
        return step;
    }

    public static boolean isFinished() {
        return step >= STEPS.length;
    }

    public static void advance(int by) {
        step += by;
    }

    static String[] textsOf(int index) {
        return index >= 0 && index < STEPS.length ? STEPS[index] : new String[0];
    }
}
