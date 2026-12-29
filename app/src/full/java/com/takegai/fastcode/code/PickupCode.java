package com.takegai.fastcode.code;

/**
 * 一条取件码记录。
 *
 * <p>存这几样：码值、时间、来源、是否已取，以及从原文里认出来的快递公司、取件点、
 * 快递单号、收货地址，和匹配上的预设地址标签（家 / 公司）。认不出来就留空串。</p>
 *
 * <p>手机号、身份证这类东西一概不认、也不存——它们对取快递没用，存下来只会变成风险。</p>
 */
public final class PickupCode {

    /** 码值，例如 1-2-3456，已经归一化成半角大写 */
    public final String code;
    /** 记录时间（毫秒） */
    public long time;
    /** 是否已经取过 */
    public boolean taken;
    /** 来源：手动 / 粘贴 / 分享 */
    public String source;
    /** 快递公司，例如「顺丰」，认不出为空串 */
    public String courier;
    /** 取件点，例如「东门菜鸟驿站 3号柜」，认不出为空串 */
    public String place;
    /** 快递单号，例如「SF1234567890123」，认不出为空串 */
    public String tracking;
    /** 收货地址，认不出为空串 */
    public String address;
    /** 命中的预设地址标签，例如「家」「公司」；没命中为空串 */
    public String addrLabel;
    /** 物品，用户自己填或点预设选的（快递 / 生鲜 / 药…），没填为空串 */
    public String goods;

    public PickupCode(String code, long time, boolean taken, String source) {
        this(code, time, taken, source, "", "", "", "");
    }

    public PickupCode(String code, long time, boolean taken, String source,
                      String courier, String place) {
        this(code, time, taken, source, courier, place, "", "");
    }

    public PickupCode(String code, long time, boolean taken, String source,
                      String courier, String place, String tracking, String address) {
        this(code, time, taken, source, courier, place, tracking, address, "");
    }

    public PickupCode(String code, long time, boolean taken, String source,
                      String courier, String place, String tracking, String address,
                      String addrLabel) {
        this(code, time, taken, source, courier, place, tracking, address, addrLabel, "");
    }

    public PickupCode(String code, long time, boolean taken, String source,
                      String courier, String place, String tracking, String address,
                      String addrLabel, String goods) {
        this.code = code;
        this.time = time;
        this.taken = taken;
        this.source = source == null ? "" : source;
        this.courier = courier == null ? "" : courier;
        this.place = place == null ? "" : place;
        this.tracking = tracking == null ? "" : tracking;
        this.address = address == null ? "" : address;
        this.addrLabel = addrLabel == null ? "" : addrLabel;
        this.goods = goods == null ? "" : goods;
    }
}
