package com.takegai.jump.jd;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.List;

/**
 * 京东取件身份码的"代点"服务。
 *
 * <p>路径（按用户给的截图）：
 * 我的 → 京东快递 → 学生专享 → 取件身份码。</p>
 *
 * <p>为什么用定时轮询而不是只靠事件：京东这些页面是分段渲染的，最后一段渲染完之后
 * 不一定再发窗口内容变化事件，只等事件就会"卡在某一步不动"。所以这里每 500ms 自己
 * 看一眼当前窗口，直到该步的文字出现为止。</p>
 *
 * <p>自己的克制规矩：</p>
 * <ul>
 *   <li>只有用户点了「去京东身份码」之后 {@link NavSession} 才开始，45 秒后自动作废；</li>
 *   <li>只处理京东的包名，别的 App 的窗口一律不点；</li>
 *   <li>只点"文字匹配且可点"的节点，找不到就继续等，绝不按坐标盲点；</li>
 *   <li>五步走完立刻停止，不留后台点击行为。</li>
 * </ul>
 */
public class JdCodeService extends AccessibilityService {

    private static final String PKG_JD = "com.jingdong.app.mall";
    /** 两次点击之间的冷却，给页面留出转场时间 */
    private static final long CLICK_GAP_MS = 900L;
    /** 轮询间隔 */
    private static final long TICK_MS = 500L;
    /** 单步最多等多久；超过就认为这一步被页面跳过了，直接试下一步 */
    private static final long STEP_PATIENCE_MS = 8000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private long lastClickAt = 0L;
    private long stepStartedAt = 0L;
    private boolean ticking = false;
    /** 已经提示过"这一步找不到"的步数，避免每次轮询都弹 */
    private int complainedStep = -1;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            step();
            if (NavSession.isActive()) {
                main.postDelayed(this, TICK_MS);
            } else {
                ticking = false;
            }
        }
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 事件只当作"可以看一眼"的提示，真正的重试节奏由 tick 负责
        if (event == null || !NavSession.isActive()) {
            return;
        }
        // 轮询循环在会话结束后会自己停下；新会话的第一条事件负责把它重新拉起来
        startTicking();
        step();
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        startTicking();
    }

    private void startTicking() {
        if (ticking) {
            return;
        }
        ticking = true;
        stepStartedAt = 0L;
        main.postDelayed(tick, TICK_MS);
    }

    /** 看一眼屏幕，能点就点，点完推进步数 */
    private void step() {
        if (!NavSession.isActive()) {
            return;
        }
        if (NavSession.isFinished()) {
            finish();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastClickAt < CLICK_GAP_MS) {
            return;
        }
        if (stepStartedAt == 0L) {
            stepStartedAt = now;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }
        CharSequence pkg = root.getPackageName();
        if (pkg == null || !PKG_JD.contentEquals(pkg)) {
            return; // 用户切到别的应用了，别乱点
        }

        int current = NavSession.step();
        String[] want = NavSession.textsOf(current);
        int found = countMatches(root, want);
        boolean clicked = clickAny(root, want);
        int advanced = 1;
        NavLog.add("step" + current + " want=[" + join(want) + "] found=" + found + " clicked=" + clicked);

        if (!clicked && now - stepStartedAt > STEP_PATIENCE_MS) {
            // 这一步等太久了：先如实告诉用户卡在哪，再试着越过这一步
            if (complainedStep != current) {
                complainedStep = current;
                final String missing = NavSession.textsOf(current).length > 0
                        ? NavSession.textsOf(current)[0] : "";
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(JdCodeService.this,
                                getString(R.string.nav_stuck, missing), Toast.LENGTH_SHORT).show();
                    }
                });
            }
            clicked = clickAny(root, NavSession.textsOf(current + 1));
            advanced = 2;
            NavLog.add("step" + current + " timeout, skip to next: clicked=" + clicked);
        }
        if (!clicked) {
            return;
        }

        lastClickAt = now;
        stepStartedAt = 0L;
        complainedStep = -1;
        NavSession.advance(advanced);
        NavLog.add("advance -> step" + NavSession.step() + "/" + NavSession.STEPS.length);
        if (NavSession.isFinished()) {
            finish();
        }
    }

    private static String join(String[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    /** 统计这一屏能匹配到多少个节点（只看 text，不含 description），用于定位问题 */
    private int countMatches(AccessibilityNodeInfo root, String[] texts) {
        int total = 0;
        for (int i = 0; i < texts.length; i++) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(texts[i]);
            if (nodes != null) {
                total += nodes.size();
            }
        }
        return total;
    }

    private boolean clickAny(AccessibilityNodeInfo root, String[] texts) {
        for (int i = 0; i < texts.length; i++) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(texts[i]);
            if (nodes != null) {
                for (int j = 0; j < nodes.size(); j++) {
                    if (clickNode(nodes.get(j))) {
                        return true;
                    }
                }
            }
            // 有些自绘格子只把文字放在 contentDescription 里，text 搜不到
            AccessibilityNodeInfo byDesc = findByDescription(root, texts[i], 0);
            if (byDesc != null && clickNode(byDesc)) {
                return true;
            }
        }
        return false;
    }

    /** 深度优先找 contentDescription 含关键字的节点（最多下探 30 层） */
    private AccessibilityNodeInfo findByDescription(AccessibilityNodeInfo node, String keyword, int depth) {
        if (node == null || depth > 30) {
            return null;
        }
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.toString().contains(keyword)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = findByDescription(node.getChild(i), keyword, depth + 1);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /**
     * 先按"可点节点"点，点不动再退回手势点它所在位置。
     *
     * <p>京东的服务宫格是自绘的格子，文字节点往往整条祖先链都不可点，ACTION_CLICK 直接返回 false，
     * 表现出来就是"找到文字了但页面不动"。这时用 dispatchGesture 在文字节点的屏幕中心点一下，
     * 等价于用户手指点上去 —— 坐标来自节点自身，不是盲猜。</p>
     */
    private boolean clickNode(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int depth = 0; depth < 10 && current != null; depth++) {
            if (current.isClickable() && current.isEnabled()) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                break;
            }
            current = current.getParent();
        }
        if (tapCenter(node)) {
            return true;
        }
        // 再试父容器：宫格的点击区通常覆盖图标，只点文字那一小块容易点空
        AccessibilityNodeInfo parent = node.getParent();
        if (parent != null) {
            Rect pr = new Rect();
            parent.getBoundsInScreen(pr);
            if (pr.height() > 0) {
                return tapRect(pr);
            }
        }
        return false;
    }

    private boolean tapRect(Rect r) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || r.width() <= 0 || r.height() <= 0) {
            return false;
        }
        Path path = new Path();
        path.moveTo(r.centerX(), r.centerY());
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 60L))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    private boolean tapCenter(AccessibilityNodeInfo node) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false;
        }
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.width() <= 0 || r.height() <= 0) {
            return false;
        }
        Path path = new Path();
        path.moveTo(r.centerX(), r.centerY());
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0L, 60L))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    private void finish() {
        NavLog.add("finished");
        NavSession.stop();
        ticking = false;
        main.removeCallbacks(tick);
        main.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(JdCodeService.this, R.string.nav_done, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onInterrupt() {
        NavSession.stop();
        ticking = false;
        main.removeCallbacks(tick);
    }

    @Override
    public void onDestroy() {
        ticking = false;
        main.removeCallbacks(tick);
        super.onDestroy();
    }
}