package com.takegai.fastcode;

/**
 * 二阶弹簧：response 是响应时间（秒），damping 是阻尼比（&lt;1 有回弹）。
 *
 * <p>半隐式 Euler + 12 子步。刚度 ω² 在 response=0.26 时约 585，单帧 16ms 直接积分会
 * 发散；切成 1.3ms 的子步后 ω²·h≈0.78，稳定且保留回弹手感。</p>
 *
 * <p><b>收敛阈值带单位，必须按数值量纲给</b>：像素类保持 {@link #EPS_PX}（0.05px，肉眼
 * 不可见）；比例 / 倍数类（缩放 1.0→1.08、行程比例 0→1、第几段 0→3）用 0.05 就粗了
 * 一个数量级——弹簧会停在离目标 5% 的地方被判「到位」，随后被使用方归零，表现为
 * 按压只放大一点点就跳回去、滑块旋钮停在刻度前几 dp、分段药丸偏出网格中心。
 * 这类弹簧在构造后 {@link #setEpsilon} 一个更细的值。</p>
 *
 * <p>收敛还要求速度足够小：只看距离会在「高速穿过目标的那一帧」误判到位，把回弹整段
 * 丢掉（damping&lt;1 的弹簧正是靠这一段才有弹性）。</p>
 */
public final class MochiSpring {

    /** 像素量纲的收敛阈值：0.05px 在 2x/3x 屏上都不可能看出来 */
    public static final float EPS_PX = 0.05f;

    public float value;
    public float target;
    public float velocity;
    /** 收敛阈值，与 value 同单位 */
    public float epsilon = EPS_PX;

    private float omega;
    private float zeta;

    public MochiSpring(float value, float response, float damping) {
        this.value = value;
        this.target = value;
        configure(response, damping);
    }

    public void configure(float response, float damping) {
        omega = 2f * (float) Math.PI / Math.max(0.05f, response);
        zeta = damping;
    }

    /** 给比例 / 倍数 / 序号这类无量纲量换一个更细的收敛阈值 */
    public MochiSpring setEpsilon(float eps) {
        if (eps > 0f) {
            epsilon = eps;
        }
        return this;
    }

    /** 直接跳到某个值并清零速度：光心按下瞬间要与手指重合，不能有拖尾 */
    public void snap(float v) {
        value = v;
        target = v;
        velocity = 0f;
    }

    /** 收敛收尾：把残留锁到目标。帧循环停下前必须调一次，静止态才是精确几何 */
    public void land() {
        value = target;
        velocity = 0f;
    }

    public void step(float dt) {
        final int sub = 12;
        float h = dt / sub;
        float k = omega * omega;
        float c = 2f * zeta * omega;
        for (int i = 0; i < sub; i++) {
            float a = -k * (value - target) - c * velocity;
            velocity += a * h;
            value += velocity * h;
        }
    }

    public boolean settled() {
        // 距离与速度同时到界才算到位：原阈值 0.0005px 过严（临界阻尼的尾巴在系统停止
        // 出帧时永远差最后一丝，done 回调不执行、层悬挂），但只看距离又会把回弹截掉。
        return Math.abs(value - target) < epsilon
                && Math.abs(velocity) < epsilon * 40f;
    }
}
