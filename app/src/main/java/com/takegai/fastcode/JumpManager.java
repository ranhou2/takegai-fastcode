package com.takegai.fastcode;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.widget.Toast;

/**
 * 跳转中心：所有"怎么打开别的 App 的某一页"的知识都放在这个类里。
 *
 * <p>入口分两组：</p>
 * <ul>
 *   <li><b>身份码</b>：淘宝、拼多多、京东 —— 取件时出示的码；</li>
 *   <li><b>查询快递</b>：淘宝、拼多多、京东、抖音、快手、得物、小红书、淘宝闪购、美团 —— 待取 / 订单列表。</li>
 * </ul>
 *
 * <p>跳转顺序（每一级失败才走下一级，全程不弹窗、不联网）：</p>
 * <ol>
 *   <li>App 内部深链（Scheme），一条条试；</li>
 *   <li>App 装了但深链没接住 → 小程序（仅淘宝/拼多多/京东有）→ 再不行就打开 App 本体；</li>
 *   <li>App 没装 → 官方 H5 页面；</li>
 *   <li>全失败 → 一句 Toast。</li>
 * </ol>
 *
 * <p>注意：这些深链都是各家 App 的内部页面入口，<b>不是</b>公开 API，
 * 版本更新后可能失效；失效时这里的兜底逻辑保证至少能打开 App 或网页。</p>
 */
public final class JumpManager {

    /** 首页两组入口。前 {@link #CODE_COUNT} 个是身份码，其余是查询。 */
    public enum Entry {
        CAINIAO_CODE,
        TAOBAO_CODE,
        TAOBAO_CAINIAO,
        PDD_CODE,
        PDD_PICK,
        JD_CODE,
        TAOBAO_PENDING,
        PDD_PENDING,
        JD_PENDING,
        DOUYIN_PENDING,
        DOUYIN_LITE_PENDING,
        KUAISHOU_PENDING,
        DEWU_PENDING,
        XHS_PENDING,
        ELEME_PENDING,
        MEITUAN_ORDER
    }

    /** 身份码组的入口个数（其余都属于"查询快递"组） */
    public static final int CODE_COUNT = 6;

    // ------------------------------------------------------------------ 包名
    private static final String PKG_TAOBAO = "com.taobao.taobao";
    private static final String PKG_CAINIAO = "com.cainiao.wireless";
    private static final String PKG_PDD = "com.xunmeng.pinduoduo";
    private static final String PKG_JD = "com.jingdong.app.mall";
    private static final String PKG_DOUYIN = "com.ss.android.ugc.aweme";
    private static final String PKG_DOUYIN_LITE = "com.ss.android.ugc.aweme.lite";
    private static final String PKG_KUAISHOU = "com.smile.gifmaker";
    private static final String PKG_KUAISHOU_LITE = "com.kuaishou.nebula";
    private static final String PKG_DEWU = "com.shizhuang.duapp";
    private static final String PKG_XHS = "com.xingin.xhs";
    private static final String PKG_ELEME = "me.ele";
    private static final String PKG_MEITUAN = "com.sankuai.meituan";
    private static final String PKG_WECHAT = "com.tencent.mm";

    // ------------------------------------------------------- 身份码（菜鸟/淘宝/拼多多/京东）
    /**
     * 菜鸟身份码：菜鸟裹裹的「出库码」页（identity_code.IdentityCodeActivity）。
     *
     * <p>{@code cainiao://router/station_code} 来自 QuickJump 的实测整理
     * （chuhe0719/QuickJump、Haven-Lv/QuickJump），比早先用过的
     * {@code cainiao://desktop/station_code} 更准：后者在不少版本上只把 App 拉到首页。</p>
     */
    private static final String[] APP_URIS_CAINIAO_CODE = {
            "cainiao://router/station_code",
            // 旧路径，仍在部分版本上有效，留作第二条
            "cainiao://desktop/station_code"
    };
    /** 菜鸟兜底：支付宝里那张"菜鸟身份码"H5（authCode 页） */
    private static final String WEB_CAINIAO_CODE =
            "https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html?bizEntry=ALIPAY_GUOGUO";

    /** 淘宝身份码：tbopen 中转页打开淘宝内的身份码 H5（xn 开头的那种码） */
    private static final String[] APP_URIS_TAOBAO_CODE = {
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code%3Fx-ssr%3Dtrue",
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html"
    };
    private static final String WEB_TAOBAO_CODE =
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code?x-ssr=true";

    /**
     * 淘宝菜鸟驿站：手淘里「菜鸟驿站」频道首页（我的站点：包裹查询、代取、收货密令、身份码）。
     *
     * <p>第一条是从当前生效的驿站页反推出来的直达链接：手淘用 TMSActivity 接住
     * {@code taobao://pages-fast.m.taobao.com/...} 并带上 {@code forceThemis=true}，
     * 落到 themis 小程序的 1100333 驿站首页。早先用的手淘分享短链
     * （{@code taobao://m.tb.cn/h.jpKC6YH}）已失效，会停在「二维码已失效」页，
     * 因此删掉，只留这条直连与后面的兜底。
     * 与 {@link #APP_URIS_TAOBAO_PENDING}（我的订单 · 待收货）是两个不同页面，别混。</p>
     */
    private static final String[] APP_URIS_TAOBAO_CAINIAO = {
            "taobao://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home?x-ssr=true&ssr=true&forceThemis=true&skeleton=true&source=ST_HOME_ICON&subSource=HOME_ICON",
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome%3Fx-ssr%3Dtrue%26source%3DST_HOME_ICON",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome%3Fx-ssr%3Dtrue%26source%3DST_HOME_ICON",
            "cainiao://desktop/package"
    };
    /** 淘宝菜鸟驿站的网页兜底：同一条驿站页直链，浏览器里也能落到驿站页 */
    private static final String WEB_TAOBAO_CAINIAO =
            "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home?x-ssr=true&ssr=true&forceThemis=true&skeleton=true&source=ST_HOME_ICON&subSource=HOME_ICON";

    /** 拼多多身份码：多多驿站取件码页（tab=ID_CODE），参数逐级退化 */
    private static final String[] APP_URIS_PDD_CODE = {
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package"
    };
    private static final String WEB_PDD_PENDING = "https://mobile.yangkeduo.com/orders.html";

    /** 拼多多取快递：最初那一版就是进这个「取件」页，不指定 tab */
    private static final String[] APP_URIS_PDD_PICK = {
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?entry_source=11&refer_page_name=login&refer_page_sn=10169",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?entry_source=11",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package",
            "pinduoduo://com.xunmeng.pinduoduo/personal.html"
    };

    private static final String WEB_PDD =
            "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0";

    /**
     * 京东身份码：京东没有独立的"身份码"页，取件码/寄件码都在订单与快递单详情里，
     * 所以这里直接落到京东订单列表（des=orderlist），再退到「我的」。
     */
    private static final String[] APP_URIS_JD_CODE = {
            // 订单列表（实测可直达，取件码在订单详情的物流里）
            "openjd://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%7D",
            // 2) 我的页 / 协议根，兜底
            "openjd://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22myJd%22%7D",
            "openjd://",
            "openapp.jdmobile://"
    };
    private static final String WEB_JD = "https://order.jd.com/center/list.action";

    /**
     

    // ------------------------------------------------------------ 查询（待取快递）
    /** 淘宝待取：淘宝内的菜鸟待取列表（校园/驿站版页面） */
    private static final String[] APP_URIS_TAOBAO_PENDING = {
            // 1) 我的订单 → 待收货（olist.htm 的 tabCode=waitConfirm 就是"待收货"那一栏）
            "taobao://m.taobao.com/tbopen/index.html?action=ali.open.nav&h5Url=https%3A%2F%2Fh5.m.taobao.com%2Fawp%2Fmtb%2Folist.htm%3FtabCode%3DwaitConfirm",
            "tbopen://m.taobao.com/tbopen/index.html?action=ali.open.nav&h5Url=https%3A%2F%2Fh5.m.taobao.com%2Fawp%2Fmtb%2Folist.htm%3FtabCode%3DwaitConfirm",
            // 2) 订单列表首页（不带 tab 参数，万一上面那条被拦）
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fh5.m.taobao.com%2Fawp%2Fmtb%2Folist.htm",
            // 3) 原来的校园/驿站待取页，兜底
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1100333%2Flast-mile-fe%2Fm-end-school-tab%2Fhome"
    };
    private static final String WEB_TAOBAO_PENDING = "https://h5.m.taobao.com/awp/mtb/olist.htm?tabCode=waitConfirm";

    private static final String[] APP_URIS_PDD_PENDING = {
            // 拼多多订单页真正认的是 type=3（待收货），实测 8.30.0 有效：
            // orders.html?type=3 打开后顶部「待收货」是选中态。
            "pinduoduo://com.xunmeng.pinduoduo/orders.html?type=3",
            // 备选：有些版本用 status 数字
            "pinduoduo://com.xunmeng.pinduoduo/orders.html?status=3",
            // 有些版本换成了 tab 参数
            "pinduoduo://com.xunmeng.pinduoduo/orders.html?tab=3",
            // 兼容旧写法：万一哪个版本只认字符串
            "pinduoduo://com.xunmeng.pinduoduo/orders.html?status=wait_receive",
            // 用 App 内置 webview 打开同一个 H5，参数由 H5 自己处理
            "pinduoduo://com.xunmeng.pinduoduo/web?url=https%3A%2F%2Fmobile.yangkeduo.com%2Forders.html%3Fstatus%3D3",
            // 订单列表首页
            "pinduoduo://com.xunmeng.pinduoduo/orders.html",
            // 个人中心（我的订单入口就在第一屏）
            "pinduoduo://com.xunmeng.pinduoduo/personal.html"
    };

    /**
     * 京东待取：订单列表 + 「待收货」筛选。
     *
     * <p>京东官方文档（JD-JSSDK 的 buildSchema）只公开了 {@code des} 这一层
     * （orderlist / myJd / cartB …），没有公开订单内的 tab 参数，
     * 所以这里按「先试带筛选参数的写法，再退回纯订单列表」的顺序发。</p>
     */
    private static final String[] APP_URIS_JD_PENDING = {
            // 1) 订单列表 + 待收货（orderStatus=3 是京东订单状态的常用编码）
            "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%2C%22orderStatus%22%3A%223%22%7D",
            // 2) 订单列表 + tabIndex（部分版本用这个）
            "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%2C%22tabIndex%22%3A%221%22%7D",
            // 3) 纯订单列表（一定能开，落到「全部订单」）
            "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%7D",
            // 4) 我的京东，再从「我的订单」进去
            "openapp.jdmobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22myJd%22%7D",
            // 5) 协议根
            "openjd://virtual?params=%7B%22category%22%3A%22jump%22%2C%22des%22%3A%22orderlist%22%7D"
    };

    /** 抖音待取：商城订单列表 → 钱包（我的快递入口） */
    private static final String[] APP_URIS_DOUYIN_PENDING = {
            "snssdk1128://ecom_order_list",
            "snssdk1128://wallet"
    };
    private static final String[] APP_URIS_DOUYIN_LITE_PENDING = {
            "snssdk2329://ecom_order_list",
            "snssdk2329://wallet"
    };

    /** 快手待取：快手小店订单列表（先在 App 内打开订单页） */
    private static final String[] APP_URIS_KUAISHOU_PENDING = {
            "kwai://webview?url=https%3A%2F%2Fapp.kwaixiaodian.com%2Fpage%2Fkwaishop-trade-order-list-app%3FlayoutType%3D4%26hyId%3DkwaishopOrder",
            "kwai://merchanthome",
            "kwai://mywallet",
            "kwai://"
    };
    private static final String[] APP_URIS_KUAISHOU_LITE_PENDING = {
            "ksnebula://webview?url=https%3A%2F%2Fapp.kwaixiaodian.com%2Fpage%2Fkwaishop-trade-order-list-app%3FlayoutType%3D4%26hyId%3DkwaishopOrder",
            "ksnebula://merchanthome",
            "ksnebula://mywallet",
            "ksnebula://"
    };
    private static final String WEB_KUAISHOU =
            "https://app.kwaixiaodian.com/page/kwaishop-trade-order-list-app?layoutType=4&hyId=kwaishopOrder";

    /** 得物待取：买家订单列表（全部 tab） */
    private static final String[] APP_URIS_DEWU_PENDING = {
            "dewuapp://m.dewu.com/router/order/buyer/orderList?tabId=0"
    };
    private static final String WEB_DEWU = "https://m.dewu.com/";

    /**
     * 小红书待取件：官方没有公开"订单列表"的 deeplink，下面几条是社区整理的常见入口，
     * 由具体到宽泛排列：订单 rn 页 → 购物页 → 首页。都接不住时开 App 本体并提示路径。
     */
    private static final String[] APP_URIS_XHS_PENDING = {
            "xhsdiscover://rn/lancer-order/order/list",
            "xhsdiscover://rn/order/list",
            "xhsdiscover://rn/lancer-order/list",
            "xhsdiscover://home"
    };
    /** 小红书主站网页只作为最后的兜底，落在首页而不是订单页 */
    private static final String WEB_XHS = "https://www.xiaohongshu.com/";

    /**
     * 淘宝闪购（独立 App，包名 me.ele，原「饿了么」）。
     *
     * <p>订单页是 {@code me.ele.orderlist.OrderListActivity}，四个标签依次是
     * 全部 / 进行中 / 待评价 / 退款 —— {@code tabIndex} 就是这里的下标。
     * 用户要的是"看一眼还有哪些没收"，停在「全部」最稳（真机 12.10.68 实测），
     * 所以第一条就带 {@code tabIndex=0}；后面两条去掉参数，防止某个版本改了取参方式。</p>
     *
     * <p>注意 {@code eleme://order} 只把 App 拉到首页，别用；能直达列表的是
     * {@code eleme://orderlist}。</p>
     */
    private static final String[] APP_URIS_ELEME_PENDING = {
            "eleme://orderlist?tabIndex=0&needGoback=true",
            "eleme://orderlist?tabIndex=0",
            "eleme://orderlist"
    };

    /**
     * 美团「全部订单」。
     *
     * <p>这条不是靠猜的：美团主 Activity（pt.homepage.activity.MainActivity）在自己的
     * intent-filter 里就注册了 {@code imeituan://www.meituan.com/orderTab}（见 manifest 里的
     * Path LITERAL: /orderTab），走的就是它给外部用的那条规则。</p>
     *
     * <p>真机 12.69.402 实测：冷启动直达订单列表且默认选中「全部」；App 在后台时也能从
     * 别的页面正确切到订单页（美团自己处理了 onNewIntent 的路由）。</p>
     *
     * <p>{@code /orderTab/} 是同一个 filter 里注册的带斜杠版本，放第二条做兜底。</p>
     */
    private static final String[] APP_URIS_MEITUAN_ORDER = {
            "imeituan://www.meituan.com/orderTab",
            "imeituan://www.meituan.com/orderTab/"
    };
    /**
     * 美团网页兜底：i.meituan.com/orderTab 会跳到美团的订单 H5。
     * 没装 App 时至少还能在浏览器里查订单，不会只留一句提示。
     */
    private static final String WEB_MEITUAN_ORDER = "https://i.meituan.com/orderTab";

    // 微信小程序：appid + 默认页。页面路径由小程序方放行，只能到首页，别指望更深的页。
    private static final String WEIXIN_MINI_JD =
            "weixin://dl/business/?appid=wx91d27dbf599dff74&path=pages/index/index";
    private static final String WEIXIN_MINI_PDD =
            "weixin://dl/business/?appid=wx32540bd863b27570&path=pages/index/index";

    private JumpManager() {
    }

    // ------------------------------------------------------------------ 对外

    public static int entryCount() {
        return Entry.values().length;
    }



    /** 广播 / 小组件传过来的字符串 → 入口 */
    public static Entry fromKey(String key) {
        if (key == null) {
            return null;
        }
        switch (key) {
            case "cainiao_code":
                return Entry.CAINIAO_CODE;
            case "taobao_cainiao":
                return Entry.TAOBAO_CAINIAO;
            case "taobao_code":
                return Entry.TAOBAO_CODE;
            case "pdd_code":
                return Entry.PDD_CODE;
            case "jd_code":
                return Entry.JD_CODE;
            case "taobao_pending":
                return Entry.TAOBAO_PENDING;
            case "pdd_pick":
                return Entry.PDD_PICK;
            case "pdd_pending":
                return Entry.PDD_PENDING;
            case "jd_pending":
                return Entry.JD_PENDING;
            case "douyin_pending":
                return Entry.DOUYIN_PENDING;
            case "douyin_lite_pending":
                return Entry.DOUYIN_LITE_PENDING;
            case "kuaishou_pending":
                return Entry.KUAISHOU_PENDING;
            case "dewu_pending":
                return Entry.DEWU_PENDING;
            case "xhs_pending":
                return Entry.XHS_PENDING;
            case "eleme_pending":
                return Entry.ELEME_PENDING;
            case "meituan_order":
                return Entry.MEITUAN_ORDER;
            default:
                return null;
        }
    }

    /** 入口 → 广播用的字符串 */
    public static String keyOf(Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return "cainiao_code";
            case TAOBAO_CODE:
                return "taobao_code";
            case TAOBAO_CAINIAO:
                return "taobao_cainiao";
            case PDD_CODE:
                return "pdd_code";
            case PDD_PICK:
                return "pdd_pick";
            case JD_CODE:
                return "jd_code";
            case TAOBAO_PENDING:
                return "taobao_pending";
            case PDD_PENDING:
                return "pdd_pending";
            case JD_PENDING:
                return "jd_pending";
            case DOUYIN_PENDING:
                return "douyin_pending";
            case DOUYIN_LITE_PENDING:
                return "douyin_lite_pending";
            case KUAISHOU_PENDING:
                return "kuaishou_pending";
            case DEWU_PENDING:
                return "dewu_pending";
            case XHS_PENDING:
                return "xhs_pending";
            case ELEME_PENDING:
                return "eleme_pending";
            case MEITUAN_ORDER:
                return "meituan_order";
            default:
                return "";
        }
    }

    /** 入口名称（Toast 用） */
    public static String titleOf(Context context, Entry entry) {
        return context.getString(titleResOf(entry));
    }

    /**
     * 跳过去以后不用再弹引导的入口。
     *
     * <p>这两家落在目标页后本来就是用户要的那一屏，再压一条 toast 只会挡住内容、
     * 每次都要等它自己消失。</p>
     */
    private static boolean quiet(Entry entry) {
        return entry == Entry.PDD_PENDING || entry == Entry.MEITUAN_ORDER;
    }

    /**
     * 主入口：按「深链 → 小程序 → App 本体 → 网页」的顺序把用户送到目标页面。
     * 全程只发 Intent，不读取、不上传任何数据。
     */
    public static void jump(Context context, Entry entry) {
        if (context == null || entry == null) {
            return;
        }

        String pkg = packageOf(entry);
        boolean installed = isInstalled(context, pkg);

        // 小红书的包名与 scheme 不能写进 <queries>（部分 ROM 会因此拒绝安装），
        // 所以查不到"装没装"，这里直接当作已安装去试深链，失败再往下走。
        if (!installed && entry == Entry.XHS_PENDING) {
            installed = true;
        }

        // 抖音/快手有极速版，主包没装就换极速版再试
        if (!installed && entry == Entry.DOUYIN_PENDING) {
            if (isInstalled(context, PKG_DOUYIN_LITE)) {
                pkg = PKG_DOUYIN_LITE;
                installed = true;
            }
        } else if (!installed && entry == Entry.KUAISHOU_PENDING) {
            if (isInstalled(context, PKG_KUAISHOU_LITE)) {
                pkg = PKG_KUAISHOU_LITE;
                installed = true;
            }
        }


        // 1) App 内部深链，一条条试
        String[] uris = appUrisOf(entry, pkg);
        for (int i = 0; i < uris.length; i++) {
            if (tryOpen(context, uris[i], pkg)) {
                // 拼多多的 type=3、美团的 /orderTab 都能自己落在目标页，不用再弹提示；
                // 其它入口仍然给一句引导，告诉用户页面在哪。
                if (!quiet(entry)) {
                    toast(context, guideOf(context, entry));
                }
                return;
            }
        }

        // 2) 装了 App：先试小程序（只有部分入口有），再退回 App 本体
        if (installed) {
            if (hasMiniProgram(entry) && openMiniProgram(context, entry)) {
                return;
            }
            if (tryOpenInstalledApp(context, pkg)) {
                if (!quiet(entry)) {
                    toast(context, guideOf(context, entry));
                }
                return;
            }
        }

        // 3) 没装 App：直接进小程序
        if (!installed && openMiniProgram(context, entry)) {
            return;
        }

        // 4) 网页兜底：先绑定目标 App（让它用 App 内 WebView 打开），再交给系统浏览器
        String web = webOf(entry);
        if (web != null && web.length() > 0) {
            if (installed && tryOpen(context, web, pkg)) {
                return;
            }
            if (tryOpen(context, web, null)) {
                return;
            }
        }

        toast(context, context.getString(R.string.toast_no_app, titleOf(context, entry)));
    }

    // ------------------------------------------------------------- 数据表

    private static String packageOf(Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return PKG_CAINIAO;
            case TAOBAO_CODE:
            case TAOBAO_CAINIAO:
            case TAOBAO_PENDING:
                return PKG_TAOBAO;
            case PDD_CODE:
            case PDD_PICK:
            case PDD_PENDING:
                return PKG_PDD;
            case JD_CODE:
            case JD_PENDING:
                return PKG_JD;
            case DOUYIN_PENDING:
                return PKG_DOUYIN;
            case DOUYIN_LITE_PENDING:
                return PKG_DOUYIN_LITE;
            case KUAISHOU_PENDING:
                return PKG_KUAISHOU;
            case DEWU_PENDING:
                return PKG_DEWU;
            case XHS_PENDING:
                return PKG_XHS;
            case ELEME_PENDING:
                return PKG_ELEME;
            case MEITUAN_ORDER:
                return PKG_MEITUAN;
            default:
                return "";
        }
    }

    private static String[] appUrisOf(Entry entry, String pkg) {
        switch (entry) {
            case CAINIAO_CODE:
                return APP_URIS_CAINIAO_CODE;
            case TAOBAO_CODE:
                return APP_URIS_TAOBAO_CODE;
            case TAOBAO_CAINIAO:
                return APP_URIS_TAOBAO_CAINIAO;
            case PDD_CODE:
                return APP_URIS_PDD_CODE;
            case PDD_PICK:
                return APP_URIS_PDD_PICK;
            case JD_CODE:
                return APP_URIS_JD_CODE;
            case TAOBAO_PENDING:
                return APP_URIS_TAOBAO_PENDING;
            case PDD_PENDING:
                return APP_URIS_PDD_PENDING;
            case JD_PENDING:
                return APP_URIS_JD_PENDING;
            case DOUYIN_LITE_PENDING:
                return APP_URIS_DOUYIN_LITE_PENDING;
            case DOUYIN_PENDING:
                return PKG_DOUYIN_LITE.equals(pkg) ? APP_URIS_DOUYIN_LITE_PENDING : APP_URIS_DOUYIN_PENDING;
            case KUAISHOU_PENDING:
                return PKG_KUAISHOU_LITE.equals(pkg) ? APP_URIS_KUAISHOU_LITE_PENDING : APP_URIS_KUAISHOU_PENDING;
            case DEWU_PENDING:
                return APP_URIS_DEWU_PENDING;
            case XHS_PENDING:
                return APP_URIS_XHS_PENDING;
            case ELEME_PENDING:
                return APP_URIS_ELEME_PENDING;
            case MEITUAN_ORDER:
                return APP_URIS_MEITUAN_ORDER;
            default:
                return new String[0];
        }
    }

    private static String webOf(Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return WEB_CAINIAO_CODE;
            case TAOBAO_CODE:
                return WEB_TAOBAO_CODE;
            case TAOBAO_CAINIAO:
                return WEB_TAOBAO_CAINIAO;
            case PDD_CODE:
            case PDD_PICK:
                return WEB_PDD;
            case PDD_PENDING:
                return WEB_PDD_PENDING;
            case JD_CODE:
            case JD_PENDING:
                return WEB_JD;
            case TAOBAO_PENDING:
                return WEB_TAOBAO_PENDING;
            case KUAISHOU_PENDING:
                return WEB_KUAISHOU;
            case DEWU_PENDING:
                return WEB_DEWU;
            case XHS_PENDING:
                return WEB_XHS;
            case MEITUAN_ORDER:
                return WEB_MEITUAN_ORDER;
            case DOUYIN_PENDING:
            case DOUYIN_LITE_PENDING:
            default:
                return ""; // 抖音没有可用的订单 H5
        }
    }

    /** 入口标题资源。公开给 UI 层用，避免各处再抄一份 switch 忘记加新入口。 */
    public static int titleRes(Entry entry) {
        return titleResOf(entry);
    }

    private static int titleResOf(Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return R.string.entry_cainiao_code;
            case TAOBAO_CODE:
                return R.string.entry_taobao_code;
            case TAOBAO_CAINIAO:
                return R.string.entry_taobao_cainiao;
            case PDD_CODE:
                return R.string.entry_pdd_code;
            case PDD_PICK:
                return R.string.entry_pdd_pick;
            case JD_CODE:
                return R.string.entry_jd_code;
            case TAOBAO_PENDING:
                return R.string.entry_taobao_pending;
            case PDD_PENDING:
                return R.string.entry_pdd_pending;
            case JD_PENDING:
                return R.string.entry_jd_pending;
            case DOUYIN_PENDING:
                return R.string.entry_douyin_pending;
            case DOUYIN_LITE_PENDING:
                return R.string.entry_douyin_lite_pending;
            case KUAISHOU_PENDING:
                return R.string.entry_kuaishou_pending;
            case DEWU_PENDING:
                return R.string.entry_dewu_pending;
            case XHS_PENDING:
                return R.string.entry_xhs_pending;
            case ELEME_PENDING:
                return R.string.entry_eleme_pending;
            case MEITUAN_ORDER:
                return R.string.entry_meituan_order;
            default:
                return R.string.app_name;
        }
    }

    /** 深链成功后给一句"接下来点哪里"的提示，只说页面位置，不碰任何数据 */
    private static String guideOf(Context context, Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return context.getString(R.string.guide_open_cainiao_code);
            case JD_CODE:
                return context.getString(R.string.guide_open_jd_code);
            case JD_PENDING:
                return context.getString(R.string.guide_open_jd_pending);
            case DOUYIN_PENDING:
                return context.getString(R.string.guide_open_douyin);
            case DOUYIN_LITE_PENDING:
                return context.getString(R.string.guide_open_douyin_lite);
            case KUAISHOU_PENDING:
                return context.getString(R.string.guide_open_kuaishou);
            case DEWU_PENDING:
                return context.getString(R.string.guide_open_dewu);
            case XHS_PENDING:
                return context.getString(R.string.guide_open_xhs);
            case ELEME_PENDING:
                return context.getString(R.string.guide_open_eleme_pending);
            case MEITUAN_ORDER:
                return context.getString(R.string.guide_open_meituan_order);
            case TAOBAO_PENDING:
                return context.getString(R.string.guide_open_taobao_pending);
            case TAOBAO_CAINIAO:
                return context.getString(R.string.guide_open_taobao_cainiao);
            case PDD_PENDING:
                return context.getString(R.string.guide_open_pdd_pending);
            case PDD_PICK:
                return context.getString(R.string.guide_open_pdd_pick);
            default:
                return "";
        }
    }

    /** 哪些入口有微信小程序可以兜底（appid 是公开的） */
    private static boolean hasMiniProgram(Entry entry) {
        return entry == Entry.JD_CODE
                || entry == Entry.JD_PENDING
                || entry == Entry.PDD_CODE
                || entry == Entry.PDD_PENDING;
    }

    // ------------------------------------------------------------- 发 Intent

    /**
     * 三层发法，保证"能解析但会被拦"和"解析不到但目标其实能吃"两种情况都覆盖：
     * 1. 隐式 intent + setPackage(目标包名)；
     * 2. 同样的 intent 不锁包名（有的 ROM 会把自定义 scheme 注册在别的组件上）；
     * 3. 把 resolveActivity 的结果显式化成 ComponentName 再发一次。
     */
    private static boolean tryOpen(Context context, String uri, String pkg) {
        if (uri == null || uri.length() == 0) {
            return false;
        }
        Uri data;
        try {
            data = Uri.parse(uri);
        } catch (RuntimeException e) {
            return false;
        }

        // 拼多多的深链页是 singleTask：App 在后台时系统只回调 onNewIntent，
        // 而它只在冷启动读一次 intent，于是停在上次那个页面。
        // 给它换个每次都不一样的 query，逼它当成新请求重新解析。
        boolean freshTask = PKG_PDD != null && PKG_PDD.equals(pkg);
        if (freshTask) {
            data = withCacheBuster(data);
        }

        if (pkg != null && pkg.length() > 0) {
            if (start(context, buildImplicit(data, pkg, freshTask))) {
                return true;
            }
        }
        if (start(context, buildImplicit(data, null, freshTask))) {
            return true;
        }
        try {
            Intent probe = buildImplicit(data, pkg);
            ResolveInfo info = context.getPackageManager().resolveActivity(probe, 0);
            if (info != null && info.activityInfo != null) {
                Intent explicit = new Intent(Intent.ACTION_VIEW, data);
                explicit.setComponent(new ComponentName(info.activityInfo.packageName, info.activityInfo.name));
                explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                return start(context, explicit);
            }
        } catch (RuntimeException ignored) {
            // 解析本身失败也算这一层失败，交给下一层
        }
        return false;
    }

    private static Intent buildImplicit(Uri data, String pkg) {
        return buildImplicit(data, pkg, false);
    }

    private static Intent buildImplicit(Uri data, String pkg, boolean freshTask) {
        Intent intent = new Intent(Intent.ACTION_VIEW, data);
        if (pkg != null && pkg.length() > 0) {
            intent.setPackage(pkg);
        }
        // 不加 CLEAR_TOP：会把目标 App 已有的任务清栈，用户回来后发现 App 首页被重置
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (freshTask) {
            // 已有任务时不复用，保证 intent 一定走 onCreate 那条冷启动路径
            intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        }
        return intent;
    }

    /** 给 URI 加一个时间戳参数，让每次的 data 都不相同 */
    private static Uri withCacheBuster(Uri data) {
        if (data == null) {
            return null;
        }
        String raw = data.toString();
        String sep = raw.indexOf('?') >= 0 ? "&" : "?";
        try {
            return Uri.parse(raw + sep + "_t=" + System.currentTimeMillis());
        } catch (RuntimeException e) {
            return data;
        }
    }

    private static boolean start(Context context, Intent intent) {
        try {
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (SecurityException e) {
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 打开 App 本体（不带任何页面参数） */
    private static boolean tryOpenInstalledApp(Context context, String pkg) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            return start(context, intent);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 微信小程序兜底：明文 scheme 不需要 ticket，但只能落到小程序首页 */
    private static boolean openMiniProgram(Context context, Entry entry) {
        String uri;
        switch (entry) {
            case JD_CODE:
            case JD_PENDING:
                uri = WEIXIN_MINI_JD;
                break;
            case PDD_CODE:
            case PDD_PENDING:
                uri = WEIXIN_MINI_PDD;
                break;
            default:
                return false;
        }
        if (!isInstalled(context, PKG_WECHAT)) {
            return false;
        }
        return tryOpen(context, uri, PKG_WECHAT);
    }

    /** 判断 App 是否安装（Android 11+ 需要 manifest 里声明 <queries>） */
    public static boolean isInstalled(Context context, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void toast(Context context, String text) {
        if (text == null || text.length() == 0) {
            return;
        }
        UiToast.show(context, text);
    }

}
