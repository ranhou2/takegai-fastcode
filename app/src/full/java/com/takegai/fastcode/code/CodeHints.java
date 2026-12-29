package com.takegai.fastcode.code;

/**
 * 取件码的两条「提示」：可能过期了、识别把握低。
 *
 * <p>都不改数据结构，按记录里的时间和已识别字段现算——老数据、备份恢复回来的数据
 * 也能立刻得到同样的提示，不需要迁移。</p>
 */
public final class CodeHints {

    /** 驿站 / 快递柜一般保留 7 天，超过就提示用户先确认再去 */
    private static final long EXPIRE_MILLIS = 7L * 24L * 60L * 60L * 1000L;

    private CodeHints() {
    }

    /** 待取且入袋超过 7 天：大概率已被退回 */
    public static boolean maybeExpired(PickupCode item) {
        return item != null && !item.taken && item.time > 0
                && System.currentTimeMillis() - item.time > EXPIRE_MILLIS;
    }

    /**
     * 识别把握低：自动识别来的，却既没认出快递公司也没认出取件点。
     *
     * <p>用户手动敲的码不算——那就是明确知道自己要存什么。粘贴 / 短信 / 读屏 / OCR
     * 进来的裸码才需要提醒核对。</p>
     */
    public static boolean needsReview(PickupCode item) {
        if (item == null || item.taken) {
            return false;
        }
        if ("手动".equals(item.source)) {
            return false;
        }
        return item.courier.length() == 0 && item.place.length() == 0;
    }
}
