package com.takegai.fastcode.code;

import android.content.Context;

/**
 * 存一条取件码的统一入口。
 *
 * <p>以前「快递公司 / 取件点 / 地址」在粘贴识别、截图 OCR、读屏、短信回补四五条路上
 * 各写一遍，加一个字段就要改四五处，改漏一处那条路存下来的记录就少一截信息。
 * 这里收成一个方法：谁来都交出「码 + 整段文字 + 这条码附近的一段」，剩下的抽取、
 * 预设地址匹配、入库、去重全在这里做。</p>
 *
 * <p>预设地址匹配放在这里而不是界面里，是因为「扫描后立刻知道是哪儿的件」要在入库那一刻
 * 就定下来：标签跟着记录走，列表、详情、桌面小组件读的都是同一个字段。</p>
 */
public final class CodeSaver {

    /** 一次保存的结果：入没入库、贴上了哪个地址标签 */
    public static final class Saved {
        /** {@link CodeStore#ADD_NEW} / {@link CodeStore#ADD_EXISTS} / {@link CodeStore#ADD_TAKEN} */
        public final int state;
        /** 命中的预设地址标签（家 / 公司…），没命中为空串 */
        public final String label;
        /** 最终存下的地址（可能是从预设补全的） */
        public final String address;

        Saved(int state, String label, String address) {
            this.state = state;
            this.label = label == null ? "" : label;
            this.address = address == null ? "" : address;
        }

        public boolean isNew() {
            return state == CodeStore.ADD_NEW;
        }

        public boolean isTaken() {
            return state == CodeStore.ADD_TAKEN;
        }
    }

    private CodeSaver() {
    }

    /**
     * @param text       整段文字（整条短信 / 整屏 / 分享进来的原文），用来兜底找公司和地址
     * @param scope      这条码自己那一段（一个气泡、上下几行），为空时退回整段
     * @param reviveTaken 用户手动敲进来的码传 true：明确要我加，就把「已取」翻回来；
     *                    识别/扫描一律传 false——取过的件不该被一条旧短信重新顶到最上面
     */
    public static Saved save(Context context, String code, String text, String scope,
                             String source, boolean reviveTaken) {
        return save(context, code, text, scope, source, reviveTaken, true);
    }

    /**
     * 同上，多一个开关控制「已经有、还没取」的码要不要刷新时间并置顶。
     *
     * @param touchExisting 回补历史短信时传 false：只补信息，时间和顺序都不动，
     *                      否则点一次「读取短信」三天内的老码全被改时间、冲乱首页
     */
    public static Saved save(Context context, String code, String text, String scope,
                             String source, boolean reviveTaken, boolean touchExisting) {
        if (code == null || code.length() == 0) {
            return new Saved(CodeStore.ADD_EXISTS, "", "");
        }
        String all = text == null ? "" : text;
        String near = scope == null || scope.length() == 0 ? all : scope;

        // 公司 / 地点只认这条码自己的上下文。以前 near 认不出就拿整段 all 兜底，
        // 一屏四个卡片时会把第一家公司的名字贴给所有码，还会串出「圆通顺丰」。
        String courier = CodeMeta.courier(near, code);
        String place = CodeMeta.place(near);
        // 菜鸟驿站的站点名就是「XX号楼店」这种写法。卡片这一块里没有
        // 「【菜鸟驿站】」抬头时公司会空着，列表里只剩一串地址；
        // 按站点名的命名习惯补回「驿站代收」，不影响别家的驿站/快递柜。
        if (courier.length() == 0 && place.endsWith("号楼店")) {
            courier = "驿站代收";
        }
        String tracking = CodeMeta.tracking(all);
        if (courier.length() == 0 && tracking.length() > 0) {
            // 文字里没写公司名，但单号前缀能看出来（SF→顺丰 / YT→圆通…）
            courier = CodeMeta.courierFromTracking(tracking);
        }
        String address = CodeMeta.address(near);
        if (address.length() == 0) {
            address = CodeMeta.address(all);
        }

        // 地址本身像哪条预设；不像再看这段文字里有没有预设的「小区名 + 楼栋」。
        // 就近那一段优先，实在没有才看整段——整条短信里可能同时提到好几个人家。
        AddressBook.Match match = AddressBook.resolve(context, address, near);
        if (match == null && near != all && all.length() > 0) {
            match = AddressBook.resolve(context, address, all);
        }
        String label = "";
        if (match != null) {
            label = match.preset.label;
            // 预设存的是「取件点」而不是收货地址：站点没认出来时拿它补上。
            // 别再往地址栏里塞驿站名，否则列表里会出现「地址 = 菜鸟驿站」这种怪东西
            if (place.length() == 0) {
                place = match.preset.address;
            }
        }

        int state = CodeStore.addEx(context, code, source, courier, place, tracking,
                address, label, reviveTaken, touchExisting);
        return new Saved(state, label, address);
    }

    /**
     * 已经存过的码只补信息：文字层先命中码、地址在截图里时用。
     *
     * <p>和 {@link #save} 用同一套抽取规则，但不新增、不改时间、不改「已取」，
     * 只把空的快递公司 / 驿站 / 单号 / 地址填上。</p>
     */
    public static void fillMeta(Context context, String code, String text, String scope) {
        if (code == null || code.length() == 0) {
            return;
        }
        String all = text == null ? "" : text;
        String near = scope == null || scope.length() == 0 ? all : scope;
        String courier = CodeMeta.courier(near, code);
        String place = CodeMeta.place(near);
        if (place.length() == 0) {
            // 短信里的地址经常在卡片表格里，离码好几行；整段再找一次
            place = CodeMeta.place(all);
        }
        if (courier.length() == 0) {
            courier = CodeMeta.courier(all, code);
        }
        if (courier.length() == 0 && place.endsWith("号楼店")) {
            courier = "驿站代收";
        }
        String tracking = CodeMeta.tracking(all);
        if (courier.length() == 0 && tracking.length() > 0) {
            courier = CodeMeta.courierFromTracking(tracking);
        }
        String address = CodeMeta.address(near);
        if (address.length() == 0) {
            address = CodeMeta.address(all);
        }
        CodeStore.fillMeta(context, code, courier, place, tracking, address);
    }
}
