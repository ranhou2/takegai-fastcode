package com.takegai.fastcode.code;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从一段文字里挑出取件码 / 取餐码。
 *
 * <p>只用正则，不引入 OCR 与任何第三方库：先把全角数字、各种横杠统一成半角，
 * 再按「带标签 → 带几何形状 → 字母数字串 → 短纯数字」四级打分。</p>
 *
 * <p>带标签的几乎全收（驿站/快递柜/餐口的写法太杂，1 位数字也认），
 * 不带标签的才保守：至少 3 位数字，且排掉日期、手机号、运单号。</p>
 */
public final class CodeExtractor {

    private CodeExtractor() {
    }

    /**
     * 标签词：驿站、快递柜、餐口、外卖、取件编号都在这里。
     *
     * <p>各家叫法不一样——丰巢说「取件码」，菜鸟说「取货码」，京东柜说「开柜码」，
     * 盒马/美团优选用「自提码」，商场核销用「核销码」，都收进来。</p>
     */
    private static final String LABEL_WORDS =
            "(?:请凭|凭|取件码|取货码|提货码|取餐码|取餐号|取件号|取货号|提货号|取件编号|取货编号"
                    + "|取件密码|取货密码|提货密码|领取码|领取号|码号|凭证码|取件凭证|验证码|密码|code"
                    + "|出库码|自提码|核销码|门店码|开柜码|柜机码|云柜码|包裹码"
                    + "|取单码|取单号|取茶号|取茶码|取餐编号|券码|啡快口令|排队号|取号码|桌号|取号)";

    /**
     * 带标签的码：标签后跟一段由字母数字和横杠组成的 token。
     *
     * <p>放宽到 1 位数字是故意的——有些快递柜只给「取件码 7」这种一位数。
     * 因为有标签兜着，误认风险很小。</p>
     */
    private static final Pattern LABELLED = Pattern.compile(
            LABEL_WORDS + "\\s*[:：]?\\s*(?:是|为|no\\.?|is|are|:)?\\s*"
                    + "(\\d{2}(?:[ \\t]\\d{2}){1,3}"          // 丰巢式空格分段：47 29 61
                    + "|[A-Za-z0-9]{1,6}(?:-{1,3}[A-Za-z0-9]{1,6}){0,3})"
                    + "(?![A-Za-z0-9])",
            Pattern.CASE_INSENSITIVE);

    /**
     * 不可能被拿去当登录验证码的取件标签。带这些标签的候选不再做 OTP 语境检查：
     * 京东快递的标准文案就是「取件码：583716，有效期3天」，「有效期」是
     * {@link #OTP_CONTEXT} 里的词，不作豁免的话最常见的取件短信一条都存不下来。
     * 词表刻意不含「验证码 / 密码 / 券码 / 取餐码」这些两种场景共用的词。
     */
    private static final Pattern PICKUP_STRICT_LABEL = Pattern.compile(
            "取件码|取货码|提货码|取件号|取货号|提货号|取件编号|取货编号"
                    + "|取件密码|取货密码|提货密码|领取码|领取号|凭证码|取件凭证"
                    + "|出库码|自提码|核销码|开柜码|柜机码|云柜码|包裹码");

    /** 三段式 1-2-3456（菜鸟驿站最常见），末段放宽到 1 位 */
    private static final Pattern THREE = Pattern.compile(
            "(?<![0-9A-Za-z-])(\\d{1,3}-\\d{1,2}-\\d{1,5})(?![0-9A-Za-z-])");

    /** 二段式 1-2345（部分驿站、快递柜） */
    private static final Pattern TWO = Pattern.compile(
            "(?<![0-9A-Za-z-])(\\d{1,3}-\\d{2,5})(?![0-9A-Za-z-])");

    /** 四段式 A1-2-3-45 */
    private static final Pattern FOUR = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z]?\\d{1,2}-\\d{1,2}-\\d{1,2}-\\d{1,3})(?![0-9A-Za-z-])");

    /** 字母前缀三段式 A1-2-3456 */
    private static final Pattern LETTER_THREE = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z]\\d{1,2}-\\d{1,5}-\\d{1,5})(?![0-9A-Za-z-])");

    /** 字母-横杠-数字 D-12345，以及字母紧贴数字 D12345 */
    private static final Pattern LETTER_DASH = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z]{1,3}-?\\d{3,6})(?![0-9A-Za-z-])");

    /**
     * 字母开头的多段码：<code>MY-2-8701</code>、<code>SF-1-2345</code>、<code>Y-11-4</code>。
     *
     * <p>兔喜生活发的是 MY-2-8701，得物的待取件页是 Y-11-4——前面几段是站点/柜机编号，
     * 最后一段是码。得物这种每段都可能只有一位，所以末段放宽到 1 位；
     * 原来的 2~5 位会让 Y-11-4 整条漏掉。</p>
     */
    private static final Pattern LETTER_DASH_THREE = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z]{1,3}-\\d{1,3}(?:-\\d{1,5}){1,2})(?![0-9A-Za-z-])");

    /** 纯数字兜底：只在整段文字很短时启用（见 extract） */
    private static final Pattern BARE = Pattern.compile("(?<![0-9A-Za-z-])(\\d{3,8})(?![0-9A-Za-z-])");

    // ------------------------------------------------------------ 取餐 / 排队 / 口令

    /**
     * 桌型 + 号位：<code>小桌A3</code>、<code>中桌 B12</code>、<code>大桌23A</code>。
     *
     * <p>餐厅排队的叫号就是这个形状。规则表里要求「必须字母数字混合」，
     * 因为纯数字的桌号（「3 号桌」）跟门牌、时间分不开。</p>
     */
    private static final Pattern QUEUE_DESK = Pattern.compile(
            "(?:小桌|中桌|大桌|散桌|包间)\\s*([A-Za-z]{1,2}\\d{1,3}|\\d{1,3}[A-Za-z]{1,2})");

    /**
     * 纯号位：<code>A3号</code>、<code>12台</code>。
     *
     * <p>后面的「号/桌/台/单」是必须的——没有它，购物小票上的任何一个
     * 「A3」都会被当成排队号。</p>
     */
    private static final Pattern QUEUE_PLAIN = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z]{1,2}\\d{1,3}|\\d{1,3}[A-Za-z]{1,2})(?=[A-Za-z]{0,2}号|\\s*(?:桌|台|单))");

    /**
     * 星巴克啡快口令：<code>17.超常发挥</code>、<code>M707.你的脚步有力量</code>。
     *
     * <p>取餐时店员喊的不是数字，是这一串「编号.四字词」，光存编号没法用。
     * 只在整屏出现「啡快口令」时才启用，否则商品名里的「1.拿铁」也会被收进来。</p>
     */
    private static final Pattern SLOGAN = Pattern.compile(
            "([A-Za-z]{0,4}\\d{1,3}[.．][\\u4e00-\\u9fa5A-Za-z0-9]{2,12})");

    /** 口令后面常直接跟着正文（OCR 会把空格并掉），在这些词处截断 */
    private static final Pattern SLOGAN_STOP = Pattern.compile("请|到店|领取|取餐|取单|【|，|。|;|；");

    /** 触发星巴克口令的上下文词 */
    private static final Pattern SLOGAN_HINT = Pattern.compile("啡快|口令|取餐口令");

    /**
     * 这个候选只是口令的前半截吗：<code>17</code> 后面紧跟着 <code>.</code> 和一个汉字。
     *
     * <p>「啡快口令 17.超常发挥」里，标签规则会先抓到「17」，把整句口令挡掉——
     * 而店员喊的是「17 号超常发挥」，光存 17 等于没存。所以这种半截候选直接跳过，
     * 交给口令规则去收完整的。</p>
     */
    private static boolean isSloganHead(String text, int end) {
        if (end < 0 || end + 1 >= text.length()) {
            return false;
        }
        char dot = text.charAt(end);
        if (dot != '.' && dot != '．') {
            return false;
        }
        char next = text.charAt(end + 1);
        return next >= '\u4e00' && next <= '\u9fa5';
    }

    /**
     * 把星巴克口令收进结果（只在「啡快 / 口令」在场时）。
     *
     * <p>口令的形状是「编号.四字词」，和普通码完全不同，所以单列一条规则；
     * 分数给到 90，比裸数字高，这样「17.超常发挥」会排在「17」前面。</p>
     */
    private static void appendSlogan(List<Hit> hits, String text) {
        if (!SLOGAN_HINT.matcher(text).find()) {
            return;
        }
        Matcher slogan = SLOGAN.matcher(text);
        while (slogan.find()) {
            String value = slogan.group(1).replace('．', '.');
            // 「17.超常发挥请到店取餐」：空格被并掉了，得在正文处截回来
            Matcher stop = SLOGAN_STOP.matcher(value);
            if (stop.find() && stop.start() > 2) {
                value = value.substring(0, stop.start());
            }
            if (value.length() >= 4 && value.length() <= 20) {
                hits.add(new Hit(value, 95));
            }
        }
    }

    /** 叫号后面直接跟的号位：<code>叫号 A3</code>、<code>取号 B12</code> */
    private static final Pattern QUEUE_AFTER = Pattern.compile(
            "(?:叫号|取号|过号)\\s*[:：]?\\s*([A-Za-z]{1,2}\\d{1,3}|\\d{1,3}[A-Za-z]{1,2})(?![0-9A-Za-z])");

    /** 兜底判据：这段话哪怕没写「取件码」，只要提到柜子/驿站/取件，里面的孤立数字就可疑 */
    private static final Pattern PICKUP_HINT =
            Pattern.compile("取件|取货|提货|自提|快递柜|智能柜|自提柜|驿站|代收点|快递超市|收发室");

    /** 日期长得像三段码，必须排掉 */
    private static final Pattern DATE_LIKE = Pattern.compile("^(19|20)\\d{2}-\\d{1,2}-\\d{1,2}$");

    /** 手机号 / 运单号这类长串，别当码 */
    private static final Pattern TOO_LONG = Pattern.compile("^\\d{11,}$");

    /** 单条结果：码值 + 可信度 */
    private static final class Hit {
        final String code;
        final int score;

        Hit(String code, int score) {
            this.code = code;
            this.score = score;
        }
    }

    /** 全角转半角 + 各种横杠归一 */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '０' && c <= '９') {
                sb.append((char) ('0' + (c - '０')));
            } else if (c >= 'Ａ' && c <= 'Ｚ') {
                sb.append((char) ('A' + (c - 'Ａ')));
            } else if (c >= 'ａ' && c <= 'ｚ') {
                sb.append((char) ('a' + (c - 'ａ')));
            } else if (c == '－' || c == '—' || c == '–' || c == '―' || c == '﹣'
                    || c == '−' || c == '_' || c == '~' || c == '～') {
                sb.append('-');
            } else if (c == '　' || c == '\u00A0' || c == '\u2007' || c == '\u202F'
                    || c == '\u200B' || c == '\uFEFF') {
                // 全角空格、不换行空格、窄空格、零宽空格：微信/短信粘贴里很常见，
                // 而 Java 的 \s 只认 ASCII 空白，不归一化就会让「请凭 577700」断成两截
                sb.append(' ');
            } else if (c == '【' || c == '】' || c == '「' || c == '」'
                    || c == '『' || c == '』' || c == '“' || c == '”') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        // 空格夹在横杠两侧时并回去：OCR 和各家的排版常把「8-6-9374」写成「8 - 6 - 9374」，
        // 不并的话首段会被单独当成一个码。只处理横向空白，换行保留（分段要用）。
        String grouped = sb.toString().replaceAll("[ \\t\\u00A0]*-[ \\t\\u00A0]*", "-");
        // 得物待取件页的「Y-11-4」常被 OCR 读成「¥-11-4」：只在「货币符号 + 横杠」
        // 这个组合上换成 Y。价格「¥89」没有横杠不会被改；「¥-5」就算被换也过不了码形校验。
        String fixed = grouped.replaceAll("(?<![0-9A-Za-z])[¥￥]-", "Y-");
        return stripSelfUi(repairOcr(fixed));
    }

    /**
     * 自己界面上的提示语。截图识屏时，「这一屏没看到取件码」这句 toast 会被一起 OCR 进来，
     * 里面的「取件码」三个字会打开兜底规则，把状态栏的发送号码（130360）当成码。
     * 解析前先把这句抹掉；OCR 也可能把「件」认成「性」，一并兼容。
     */
    private static final Pattern SELF_UI = Pattern.compile(
            "这一屏\\s*(?:没|没有)\\s*(?:看到|看见)?\\s*取[件性]码|没发现取[件性]码");

    private static String stripSelfUi(String text) {
        if (text == null || text.length() == 0) {
            return text;
        }
        if (text.indexOf("这一屏") < 0 && text.indexOf("没发现") < 0) {
            return text;
        }
        return SELF_UI.matcher(text).replaceAll(" ");
    }

    /** 汉字之间被 OCR 塞进去的空格，只并横向空白（换行得留着，整屏抽取靠空行分段） */
    private static final Pattern CJK_SPACE = Pattern.compile(
            "(?<=[\\u4e00-\\u9fa5A-Za-z0-9-])[ \\t]+(?=[\\u4e00-\\u9fa5])");

    /** OCR 把竖笔画认出来的残渣，留着会切断码 */
    private static final String[] CHAR_REMOVALS = {"|"};

    /**
     * OCR 常错的词，按「从左到右、先长后短」的顺序替换。
     *
     * <p>这些不是瞎猜的，都是从真实短信截图里撞出来的：微信把「取件码」认成「取性码」、
     * 把「请凭」认成「靖凭」、把「取餐号」认成「取養号」。20px 字高下「件/性」「请/靖」
     * 「餐/養」的笔画数几乎一样，Tesseract 认错很正常，但它错一个词整条短信就认不出标签，
     * 码明明在屏幕上却识别不到。</p>
     *
     * <p>只改词、不拆成单字替换：「己到」「前住」必须是完整词才换，
     * 否则「自己到底」会被改成「自到底」。</p>
     */
    private static final String[][] OCR_FIXES = {
            {"包 裹", "包裹"},
            {"己到", "已到"},
            {"己至", "已至"},
            {"取性码", "取件码"},
            {"前住", "前往"},
            {"取養号", "取餐号"},
            {"靖凭", "请凭"},
            {"冰域", "冰城"},
            // 「鸟」和「乌」只差一点，20px 字高下几乎必然认错，而这个字就长在
            // 「菜鸟驿站」里——认错了驿站名和快递公司就都抽不出来
            {"菜乌驿站", "菜鸟驿站"},
            {"菜乌驿", "菜鸟驿"},
            {"菜乌站", "菜鸟站"},
            {"菜乌", "菜鸟"},
            // 「兔」和「免」在印刷体里只差那一点，短信里「兔喜」十次有八次认成「免喜」
            {"免喜生活", "兔喜生活"},
            {"免喜快递柜", "兔喜快递柜"},
            {"免喜", "兔喜"},
    };

    /**
     * 修一遍 OCR 常见的错字。
     *
     * <p>顺序有讲究：先并空格（「包 裹」→「包裹」），再删残渣，最后换词。
     * 反过来先换词的话，「包 裹」中间那个空格还在，怎么换都换不上。</p>
     */
    private static String repairOcr(String text) {
        if (text.length() == 0) {
            return text;
        }
        String out = CJK_SPACE.matcher(text).replaceAll("");
        for (int i = 0; i < CHAR_REMOVALS.length; i++) {
            if (out.indexOf(CHAR_REMOVALS[i]) >= 0) {
                out = out.replace(CHAR_REMOVALS[i], "");
            }
        }
        for (int i = 0; i < OCR_FIXES.length; i++) {
            if (out.contains(OCR_FIXES[i][0])) {
                out = out.replace(OCR_FIXES[i][0], OCR_FIXES[i][1]);
            }
        }
        return out;
    }

    /**
     * 抽出最可信的一个码。
     *
     * @return 归一化后的码值（大写字母、半角横杠），识别不到返回 null
     */
    public static String extract(String raw) {
        List<String> all = extractAll(raw);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * 抽出这段文字里所有像码的东西，按可信度从高到低。
     *
     * <p>一次粘贴好几个包裹的短信时，几条码能一起存下来，不用来回切。</p>
     */
    /**
     * 纯状态通知：电商「有件但不给码」的推送（订单签收 / 骑士接单 / 商品派送 /
     * 已超 N 小时未取 / 待取件提醒…）。它们含「取件」「快递」字样却一个码都没有，
     * 整屏里又常混着订单号、时间，容易被三级兜底捞出一个假码。
     *
     * <p>判据刻意保守：命中状态词、且整段连一个「带横杠码形 / 4~8 位孤立数字」
     * 都没有，才短路。真短信里写了「包裹已派送」又给了取件码的，不会被误杀。</p>
     */
    private static final Pattern STATUS_NOTICE = Pattern.compile(
            "订单签收提醒|订单物流|商品派送通知|骑士已?接单|包裹已寄出|商品退货提醒"
                    + "|上门取件|正在派送|派送中|已签收|待取件提醒|商品待取件|"
                    + "请尽快取件|超\\s*\\d+\\s*小时未取|避免丢餐|记得取餐");

    /** 有没有任何「像码」的东西：带横杠的段，或一段 4~8 位数字 */
    private static final Pattern CODE_SHAPE_ANY = Pattern.compile(
            "(?<![0-9A-Za-z-])[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,6}){1,3}(?![0-9A-Za-z-])"
                    + "|(?<![0-9A-Za-z])\\d{4,8}(?![0-9A-Za-z])");

    /**
     * 一条短信里几个码用「、，,；;/ 和及与」连写：
     * <pre>取件码1-1-1111、2-2-2222、3-3-3333 ／ 请凭1-3-1257, 2-4-0274等取件码</pre>
     *
     * <p>老规则「带标签只认紧跟的第一个」，第二个往后全丢。这里单独找「码 + 分隔符 + 码」
     * 的簇，把每个成员都补进结果，不动主流程的分支顺序，风险最小。</p>
     */
    private static final Pattern CLUSTER_ITEM = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,6}){1,3}|\\d{4,8})(?![0-9A-Za-z-])");

    private static boolean isPureStatusNotice(String text) {
        return STATUS_NOTICE.matcher(text).find() && !CODE_SHAPE_ANY.matcher(text).find();
    }

    /** 把簇里剩下的码补进已有结果；不成簇的单个候选不碰（那是主流程的活） */
    private static List<String> withClusters(List<String> base, String text) {
        if (text == null || text.length() == 0) {
            return base;
        }
        // 没有取件语境时，商品价格表、日期列表也可能长得像「码簇」，别碰
        if (!PICKUP_HINT.matcher(text).find() && !LABEL_ANY.matcher(text).find()) {
            return base;
        }
        List<String> out = new ArrayList<String>(base);
        List<int[]> spans = new ArrayList<int[]>();
        List<String> vals = new ArrayList<String>();
        Matcher m = CLUSTER_ITEM.matcher(text);
        while (m.find()) {
            String v = tidy(m.group(1));
            if (!isPlausible(v) || looksLikeNoise(text, v, m.start(1), m.end(1))
                    || aroundOtpContext(text, m.start(1), m.end(1))) {
                continue;
            }
            spans.add(new int[]{m.start(1), m.end(1)});
            vals.add(v);
        }
        int i = 0;
        while (i < vals.size()) {
            int j = i;
            while (j + 1 < vals.size()
                    && isClusterGap(text, spans.get(j)[1], spans.get(j + 1)[0])) {
                j++;
            }
            if (j > i) {
                // 至少两个成员才叫簇；单个的交给主流程，避免放宽口径
                for (int k = i; k <= j; k++) {
                    if (!out.contains(vals.get(k))) {
                        out.add(vals.get(k));
                    }
                }
            }
            i = j + 1;
        }
        return out;
    }

    /**
     * 两个码之间只隔分隔符和短空白才算同一簇（中间夹了汉字就是两条无关短信）。
     *
     * <p>读屏读聊天/短信气泡时，换行是排版的一部分：「319-2-8630,\n168-1-7279」
     * 和「319-2-8630\n168-1-7279」都是同一条消息里的两个码。以前换行不在
     * 允许表里，第二个码永远进不来，表现就是一条消息只认出一个码。
     * 空行（两条消息之间）仍不放行：最多容两个换行，且中间必须有逗号/顿号
     * 这类分隔符，纯粹的「码\n码」只容一个换行。</p>
     */
    private static boolean isClusterGap(String text, int from, int to) {
        if (to - from > 12 || to < from) {
            return false;
        }
        int newlines = 0;
        boolean separator = false;
        for (int p = from; p < to; p++) {
            char c = text.charAt(p);
            if (c == '\n' || c == '\r') {
                newlines++;
                if (newlines > 2) {
                    return false;
                }
                continue;
            }
            if (c == ' ' || c == '\t') {
                continue;
            }
            if (c == ',' || c == '，' || c == '、' || c == ';' || c == '；' || c == '/') {
                separator = true;
                continue;
            }
            if (c == '和' || c == '及' || c == '与' || c == '以' || c == '等') {
                separator = true;
                continue;
            }
            return false;
        }
        return newlines < 2 || separator;
    }

    public static List<String> extractAll(String raw) {
        String text = normalize(raw);
        List<String> result = new ArrayList<String>();
        if (text.length() == 0) {
            return result;
        }
        if (isPureStatusNotice(text)) {
            return result;
        }
        String repaired = repairLineBreaks(text);
        merge(result, extractBlock(repaired, true));
        // 截图识别会把几段短信竖着拼成一坨，段与段之间才有空行。
        // 整段抽时「有标签就只信标签」，会把别的段里不带标签的码漏掉，所以再按段抽一遍。
        String[] blocks = repaired.split("\\n[ \\t]*\\n");
        if (blocks.length > 1) {
            for (int i = 0; i < blocks.length; i++) {
                merge(result, extractBlock(blocks[i], false));
            }
        }
        return dropFragments(withClusters(result, repaired));
    }

    private static void merge(List<String> into, List<String> more) {
        for (String code : more) {
            if (!into.contains(code)) {
                into.add(code);
            }
        }
    }

    /**
     * 去掉「同一个码的另一种写法」：OCR 有时把 53-5-3355 又读成 55335，
     * 两条并存会让列表里出现一真一假的重复项。
     */
    private static List<String> dropFragments(List<String> codes) {
        List<String> out = new ArrayList<String>();
        for (String code : codes) {
            if (code.indexOf('-') < 0) {
                boolean redundant = false;
                for (String other : codes) {
                    if (other.indexOf('-') >= 0 && other.replace("-", "").equals(code)) {
                        redundant = true;
                        break;
                    }
                }
                if (redundant) {
                    continue;
                }
            }
            out.add(code);
        }
        return out;
    }

    /**
     * 把「从中间断开」的码接回去。
     *
     * <p>OCR 常在横杠处换行（上一行以 "4-2" 结尾、下一行以 "-8890" 开头），
     * 接回去这条才算一条完整的码。只在两边都以数字或横杠收尾/开头时才接，
     * 普通换行不动。</p>
     */
    private static String repairLineBreaks(String text) {
        String[] lines = text.split("\\n", -1);
        StringBuilder sb = new StringBuilder(text.length());
        String tail = "";
        boolean hadBlank = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) {
                hadBlank = true;
                continue;
            }
            if (sb.length() == 0) {
                sb.append(line);
            } else if (shouldGlue(tail, line)) {
                // 中间隔了空行也接：OCR 常在横杠处断行，还顺手插了空行
                sb.append(line);
            } else {
                sb.append(hadBlank ? "\n\n" : "\n").append(line);
            }
            tail = line;
            hadBlank = false;
        }
        return sb.toString();
    }

    /**
     * 只有横杠被换行截断时才接回去。
     *
     * <p>以前「上一行以数字结尾、下一行以数字开头」就接，遇到一条消息里两个码
     * 各占一行（「取件码为\n319-2-8630\n168-1-7279」）会把两条码粘成一条
     * 十九位的怪物，结果两个都认不出来。真实 OCR 断行只会断在横杠处：
     * 「4-2」+「-8890」或「4-」+「2-8890」，所以判据收紧到横杠边界。</p>
     */
    private static boolean shouldGlue(String prev, String next) {
        if (prev.length() == 0 || next.length() == 0) {
            return false;
        }
        return prev.charAt(prev.length() - 1) == '-' || next.charAt(0) == '-';
    }

    /** 只抽一段文字：标签优先，没有标签才看形状 */
    private static List<String> extractBlock(String text, boolean allowBare) {
        if (text.length() == 0) {
            return new ArrayList<String>();
        }
        List<Hit> hits = new ArrayList<Hit>();
        List<Hit> labelled = new ArrayList<Hit>();

        // 一级：带标签。任何 1~16 位的字母数字 / 横杠组合都收
        Matcher label = LABELLED.matcher(text);
        while (label.find()) {
            String value = tidy(label.group(1));
            // 「啡快口令 17.超常发挥」：标签先抓到 17，得让位给完整口令
            if (isSloganHead(text, label.end(1))) {
                continue;
            }
            // 自动抓码会把整列短信喂进来，「【哔哩哔哩】验证码628112」这类登录验证码
            // 的标签也在词表里（那是给取餐码兜底的）。以前这里只判标签后就收，
            // 结果验证码被当取件码存进去。looksLikeNoise 里的 aroundOtpContext
            // 会在候选周围找到「验证码 / 登录 / 分钟内有效」，把这类数字挡掉。
            // 标签本身就是「取件码」这类专有词时，OTP 词表（有效期/请勿转发…）
            // 不再参与拦截——真正的登录验证码短信不会管数字叫「取件码」
            boolean pickupLabel = PICKUP_STRICT_LABEL.matcher(
                    text.substring(label.start(), label.start(1))).find();
            // 全同数字（888888）是 OCR 读糊的形态：带标签也不收，
            // 真柜机不会发这种码，而 OCR 噪声恰恰最爱长这样
            if (isLabelPlausible(value) && !allSameDigit(value)
                    && !followedByUnit(text, label.end(1))
                    && !looksLikeNoise(text, value, label.start(1), label.end(1), pickupLabel)) {
                labelled.add(new Hit(value, 100 + scoreOf(value)));
            }
        }

        // 只要这段文字里有明确的标签，就只信标签后面的东西：
        // 地址里的「16-62号」「3单元」这类数字串一律不参与，避免把门牌当码存进去。
        if (!labelled.isEmpty()) {
            return toList(labelled);
        }

        // 二级：带几何形状的码（三段 / 二段 / 四段 / 字母前缀）
        // 按段抽（allowBare=false）时只认带横杠的形状：一段短信里的纯数字
        // 往往是运单尾号、电话、金额，认成码只会污染列表。
        if (allowBare || text.indexOf('-') >= 0) {
            collect(hits, THREE.matcher(text), text, 34);
            collect(hits, LETTER_THREE.matcher(text), text, 36);
            collect(hits, LETTER_DASH_THREE.matcher(text), text, 38);
            collect(hits, FOUR.matcher(text), text, 32);
            collect(hits, TWO.matcher(text), text, 26);
            collect(hits, LETTER_DASH.matcher(text), text, 24);
        }

        // 三级：整段就是一小段纯数字（「复制码值」这种），或者文字很短
        String trimmed = text.trim();
        if (allowBare && trimmed.length() <= 12) {
            Matcher bare = BARE.matcher(text);
            while (bare.find()) {
                String value = tidy(bare.group(1));
                if (isPlausible(value) && !looksLikeNoise(text, value, bare.start(1), bare.end(1))) {
                    hits.add(new Hit(value, 12));
                }
            }
        }

        // 四级：兜底。前面一条形状都没抽到，但这段话明显是在说取件
        // （提到柜子/驿站/取件），那里面孤零零的 4~8 位数字大概率就是码。
        // 「至中通圆通七号柜兔喜快递柜取件」这类没写「取件码」三个字的短信全靠这一级。
        if (hits.isEmpty() && PICKUP_HINT.matcher(text).find()) {
            Matcher bare = BARE.matcher(text);
            while (bare.find()) {
                String value = tidy(bare.group(1));
                if (value.length() >= 4 && value.length() <= 8
                        && isPlausible(value) && !allSameDigit(value)
                        && !followedByUnit(text, bare.end(1))
                        && !looksLikeNoise(text, value, bare.start(1), bare.end(1))) {
                    hits.add(new Hit(value, 10));
                }
            }
        }

        // 五级：取餐 / 排队 / 啡快口令。形状跟取件码完全不同，
        // 必须靠关键词在场才敢认，否则商城页面上的「A3」「3.拿铁」全是假的。
        appendFood(hits, text);

        return toList(hits);
    }

    /**
     * 取餐号、排队号、星巴克啡快口令。
     *
     * <p>这三类和取件码是两个世界：取件码是「数字为主、带横杠」，取餐是
     * 「A3 号」「小桌 B12」或者一整句「17.超常发挥」。放在同一套形状规则里
     * 必然互相污染，所以单独一级，并且要求现场有取餐上下文。</p>
     *
     * <p>规则来自 recognition_rules.json 的 food 段：排队要「混合字母数字」，
     * 口令要「编号 + 四字词」，都用关键词把关。</p>
     */
    private static void appendFood(List<Hit> hits, String text) {
        // 排队叫号：出现两个以上排队词才认，单个「排队」常是页面标题
        int queueHits = 0;
        Matcher q = QUEUE_WORDS.matcher(text);
        int queueAt = -1;
        while (q.find()) {
            queueHits++;
            if (queueAt < 0) {
                queueAt = q.start();
            }
        }
        if (queueHits >= QUEUE_THRESHOLD) {
            Matcher desk = QUEUE_DESK.matcher(text);
            while (desk.find()) {
                String value = tidy(desk.group(1));
                if (isQueuePlausible(value)) {
                    hits.add(new Hit(value, 88));
                }
            }
            Matcher after = QUEUE_AFTER.matcher(text);
            while (after.find()) {
                String value = tidy(after.group(1));
                if (isQueuePlausible(value)) {
                    hits.add(new Hit(value, 86));
                }
            }
            Matcher plain = QUEUE_PLAIN.matcher(text);
            while (plain.find()) {
                String value = tidy(plain.group(1));
                if (isQueuePlausible(value)) {
                    hits.add(new Hit(value, 80));
                }
            }
        }

        // 星巴克口令：必须先看到「啡快 / 口令」
        appendSlogan(hits, text);

        // 取餐号本身（KEBAB 之外的那些纯数字/短号），要求标签在场
        if (FOOD_LABEL.matcher(text).find()) {
            Matcher label = FOOD_LABELLED.matcher(text);
            while (label.find()) {
                String value = tidy(label.group(1));
                if (isLabelPlausible(value) && !looksLikeNoise(text, value, label.start(1), label.end(1))) {
                    hits.add(new Hit(value, 70));
                }
            }
        }
    }

    /** 排队上下文词，命中两个以上才启用排队规则 */
    private static final Pattern QUEUE_WORDS = Pattern.compile(
            "叫号|取号|过号|排队|迎宾台|到店就餐|还需等待|桌安排|前面还有");

    private static final int QUEUE_THRESHOLD = 2;

    /** 取餐/券码的标签，只认这一小撮，别把「验证码」也扯进来 */
    private static final Pattern FOOD_LABEL = Pattern.compile("取餐号|取餐码|取单号|取单码|取茶号|券码|桌号");

    private static final Pattern FOOD_LABELLED = Pattern.compile(
            "(?:取餐号|取餐码|取单号|取单码|取茶号|券码|桌号)\\s*[:：]?\\s*"
                    + "([A-Za-z0-9]{1,6}(?:-{1,2}[A-Za-z0-9]{1,6}){0,2})(?![A-Za-z0-9])");

    /** 排队号要字母数字混合（「A3」可以，「33」不行，那是人数或桌数） */
    private static boolean isQueuePlausible(String value) {
        if (value.length() < 2 || value.length() > 5) {
            return false;
        }
        boolean letter = false;
        boolean digit = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                digit = true;
            } else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                letter = true;
            } else {
                return false;
            }
        }
        return letter && digit;
    }

    /** 去重、按可信度排序、最多 12 条 */
    private static List<String> toList(List<Hit> hits) {
        Collections.sort(hits, new Comparator<Hit>() {
            @Override
            public int compare(Hit a, Hit b) {
                return b.score - a.score;
            }
        });
        List<String> out = new ArrayList<String>();
        for (Hit hit : hits) {
            if (!out.contains(hit.code)) {
                out.add(hit.code);
            }
            if (out.size() >= 12) {
                break;
            }
        }
        return out;
    }

    /** 兼容老调用：列出所有候选 */
    public static List<String> candidates(String raw) {
        return extractAll(raw);
    }

    // ---------------------------------------------------------------- 读屏专用

    /**
     * 标签词本身（不带捕获组），用来定位「取件码」这三个字出现的位置。
     *
     * <p>读屏的整屏文字是几十上百个节点拼起来的，标签和码中间经常隔着
     * 「复制」「查看详情」这些别的节点，所以不能要求两者紧挨着。</p>
     */
    private static final Pattern LABEL_ANY = Pattern.compile(LABEL_WORDS, Pattern.CASE_INSENSITIVE);

    /** 标签后面多远之内的东西还算是这个标签的码 */
    private static final int WINDOW_AFTER = 60;
    /** 大号数字在上、小字标签在下的排版，往回看这么远 */
    private static final int WINDOW_BEFORE = 24;

    /** 一带一码：字母数字 + 至多三段横杠连接 */
    private static final Pattern CODE_TOKEN = Pattern.compile(
            "(?<![0-9A-Za-z-])([A-Za-z0-9]{1,6}(?:-{1,3}[A-Za-z0-9]{1,6}){0,3})(?![0-9A-Za-z-])");

    /**
     * 读屏用：比 {@link #extractAll} 宽松得多，专门对付淘宝 / 拼多多这类 App 的排版。
     *
     * <p>和粘贴识别的区别在于「上下文已知」——用户是看着取件码页面主动点的按钮，
     * 所以允许在「取件码」标签前后一段范围内找码，哪怕中间夹着别的东西：</p>
     *
     * <pre>
     * 取件码          &lt;- 标签节点
     * 复制            &lt;- 中间夹着别的按钮
     * 8-6-9374        &lt;- 码在下一个卡片里
     * </pre>
     *
     * <p>标签实在没有时（例如拼多多写「自提」「核销」），退回到「整屏出现取件相关词
     * + 孤立 4~8 位数字」这条老兜底。</p>
     */
    public static List<String> extractScreenAll(String raw) {
        String text = normalize(raw);
        List<String> result = new ArrayList<String>();
        if (text.length() == 0) {
            return result;
        }
        if (isPureStatusNotice(text)) {
            return result;
        }
        String repaired = repairLineBreaks(text);

        // 一级：以「取件码」这类标签为锚，在它前后一段窗口里找码
        List<Hit> labelled = new ArrayList<Hit>();
        Matcher label = LABEL_ANY.matcher(repaired);
        while (label.find()) {
            // 「验证码 / 密码」本来在词表里是给取餐码兜底的，但文字层会把整列短信
            // 一起读进来：一条「【TapTap】363984（验证码用于登录）」里的 363984 是登录
            // 验证码，标签在它后面，lastCodeIn(head) 正好把那 6 位数字抓走。
            // 而 acceptInWindow 只看窗口内，窗口外那句「验证码用于登录」它看不到。
            // 所以在这里先看一眼标签本身：确实是 OTP 语境就整条跳过。
            // 但「取件码」这类专有标签例外——京东的页面/短信正是
            // 「取件码：583716，有效期3天」，标签后面 12 个字里就有「有效期」，
            // 不豁免的话整个标签直接被跳过，一个码都剩不下。
            boolean pickupLabel = PICKUP_STRICT_LABEL.matcher(
                    repaired.substring(label.start(), label.end())).find();
            if (!pickupLabel && isOtpLabel(repaired, label.start(), label.end())) {
                continue;
            }
            int after = Math.min(repaired.length(), label.end() + WINDOW_AFTER);
            String code = firstCodeIn(repaired, label.end(), after, pickupLabel);
            if (code != null) {
                labelled.add(new Hit(code, 100 + scoreOf(code)));
            }
            int before = Math.max(0, label.start() - WINDOW_BEFORE);
            String above = lastCodeIn(repaired, before, label.start(), pickupLabel);
            if (above != null) {
                labelled.add(new Hit(above, 92 + scoreOf(above)));
            }
        }
        if (!labelled.isEmpty()) {
            return withClusters(toList(labelled), repaired);
        }

        // 二级：整屏里带横杠的码形（含字母前缀）
        List<Hit> hits = new ArrayList<Hit>();
        collect(hits, THREE.matcher(repaired), repaired, 34);
        collect(hits, LETTER_THREE.matcher(repaired), repaired, 36);
        collect(hits, LETTER_DASH_THREE.matcher(repaired), repaired, 38);
        collect(hits, FOUR.matcher(repaired), repaired, 32);
        collect(hits, TWO.matcher(repaired), repaired, 26);
        collect(hits, LETTER_DASH.matcher(repaired), repaired, 24);
        // 不在这里直接返回：菜鸟一屏常常混着两种码（84-1-9252、12-4-6011 带横杠，
        // 034298 是纯数字）。二级一找到横杠码就 return，纯数字那条就被整屏丢了。
        // 继续走三级，让「待取件」语境把本页的裸码也收进来；分数低，不会压过横杠码。

        // 三级：这段屏幕在讲取件（驿站 / 快递柜 / 自提…），里面的孤立数字大概率是码。
        // 拼多多的「自提码 1234」、部分柜机的纯数字码全靠这一级。
        // 门槛是 4 位：3 位裸数字太容易撞上「距离您 350 米」这类文案里的数，
        // 真有三位的柜机码时它前面一定有「取件码」，一级就收走了。
        if (PICKUP_HINT.matcher(repaired).find()) {
            Matcher bare = BARE.matcher(repaired);
            while (bare.find()) {
                String value = tidy(bare.group(1));
                if (value.length() >= 4 && value.length() <= 8
                        && isPlausible(value) && !followedByUnit(repaired, bare.end(1))
                        && !looksLikeNoise(repaired, value, bare.start(1), bare.end(1))
                        && !insideDashedToken(repaired, bare.start(1), bare.end(1))) {
                    hits.add(new Hit(value, 10));
                }
            }
        }

        // 四级：取餐 / 排队 / 啡快口令。读屏也会扫到餐厅叫号页和星巴克取餐页，
        // 它们的码形跟取件码不一样，靠关键词在场才认。
        appendFood(hits, repaired);
        return withClusters(toList(hits), repaired);
    }

    /** 兜底那一级用的：这段数字其实是某个带横杠长串里的一截（如 2026-11-14 的 2026） */
    private static boolean insideDashedToken(String text, int start, int end) {
        if (start > 0 && text.charAt(start - 1) == '-') {
            return true;
        }
        return end < text.length() && text.charAt(end) == '-';
    }

    /**
     * 从「已经确定是码那一行」的窄条里取码。
     *
     * <p>和 {@link #extractScreenAll} 的分工：那个是拿一整屏文字去猜哪段是码，
     * 所以必须有标签或横杠才敢认；这个的调用方（OCR 精读）已经把那一行单独
     * 裁出来放大过了，本来就知道这一行是码——这时候还要求旁边有「取件码」
     * 三个字就说不过去了，拼多多那种「583716」独占一行、标签在几百像素外的
     * 排版会全军覆没。</p>
     *
     * <p>所以这里放松到「3~8 位纯数字也认」，但把明显的非码挡掉：
     * 全同数字、4 位年份、超长串。</p>
     */
    public static String codeFromBand(String raw) {
        if (raw == null) {
            return null;
        }
        String text = normalize(raw);
        if (text.length() == 0) {
            return null;
        }
        // 带横杠的先来：形状越特殊越可信
        Pattern[] shaped = {LETTER_DASH_THREE, LETTER_THREE, THREE, FOUR, TWO, LETTER_DASH};
        for (Pattern p : shaped) {
            Matcher m = p.matcher(text);
            while (m.find()) {
                String value = tidy(m.group(1));
                if (isPlausible(value)
                        && !followedByUnit(text, m.end(1))
                        && !looksLikeNoise(text, value, m.start(1), m.end(1))
                        && !looksLikeClock(text, m.start(1), m.end(1))
                        && !looksLikeYear(value)
                        && !allSameDigit(value)) {
                    return value;
                }
            }
        }
        // 纯数字：只有出现在「这一行几乎就是它」的时候才算。
        // 至少 4 位：3 位裸数字太容易撞上「距离您 350」「已为您省 350」这类文案，
        // 带标签的三位码在前面的标签分支已经被收走，不靠这里兜底。
        Matcher bare = BARE.matcher(text);
        while (bare.find()) {
            String value = tidy(bare.group(1));
            if (value.length() < 4
                    || !isPlausible(value) || allSameDigit(value) || looksLikeYear(value)
                    || followedByUnit(text, bare.end(1))
                    || looksLikeNoise(text, value, bare.start(1), bare.end(1))
                    || insideDashedToken(text, bare.start(1), bare.end(1))
                    || looksLikeClock(text, bare.start(1), bare.end(1))) {
                continue;
            }
            return value;
        }
        return null;
    }

    /** 000000 / 111111 这种是 OCR 读糊了的产物，不是码 */
    private static boolean allSameDigit(String value) {
        // 1~2 位的「7」「77」不是糊涂字，是驿站/柜机真会发的短码；
        // 只有 3 位以上全同（888、6666）才按 OCR 糊字处理
        if (value.length() < 3) {
            return false;
        }
        char first = value.charAt(0);
        for (int i = 1; i < value.length(); i++) {
            if (value.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    /** 4 位的 19xx / 20xx 是年份，不是取件码 */
    private static boolean looksLikeYear(String value) {
        if (value.length() != 4) {
            return false;
        }
        int v;
        try {
            v = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return false;
        }
        return v >= 1900 && v <= 2100;
    }

    /** 窗口里第一个像码的 token（紧跟在标签后面的那个最可信） */
    /**
     * 标签窗口里第一个像码的 token（紧跟在标签后面的那个最可信）。
     *
     * <p>窗口是从整段文字里截出来的 [from, to)。判定必须带着整段文字一起做：
     * 窗口尽头正好切在「319-2-86|30」中间时，只看子串会把它当成一个完整的
     * 短码收下来，屏幕上就多出一条谁也取不了的假码。</p>
     */
    private static String firstCodeIn(String full, int from, int to,
                                      boolean explicitPickupLabel) {
        if (full == null || from >= to) {
            return null;
        }
        String window = full.substring(from, to);
        // 丰巢 / 部分柜机把码排成「47 29 61」：空格分段，先试这个，否则只会截到第一段
        Matcher spaced = SPACED_CODE.matcher(window);
        while (spaced.find()) {
            String joined = spaced.group(1) + "-" + spaced.group(2) + "-" + spaced.group(3);
            int start = from + spaced.start();
            int end = from + spaced.end();
            if (!cutAtWindowEnd(full, end, to)
                    && !insideSpacedRun(full, start, end)
                    && acceptInWindow(full, joined, start, end, explicitPickupLabel)) {
                return joined;
            }
        }
        Matcher m = CODE_TOKEN.matcher(window);
        while (m.find()) {
            int start = from + m.start(1);
            int end = from + m.end(1);
            String value = tidy(m.group(1));
            if (!cutAtWindowEnd(full, end, to)
                    && acceptInWindow(full, value, start, end, explicitPickupLabel)) {
                return value;
            }
        }
        return null;
    }

    /** 窗口里最后一个像码的 token（数字在上、标签在下的排版用这个） */
    private static String lastCodeIn(String full, int from, int to,
                                     boolean explicitPickupLabel) {
        if (full == null || from >= to) {
            return null;
        }
        String window = full.substring(from, to);
        String found = null;
        Matcher spaced = SPACED_CODE.matcher(window);
        while (spaced.find()) {
            String joined = spaced.group(1) + "-" + spaced.group(2) + "-" + spaced.group(3);
            int start = from + spaced.start();
            int end = from + spaced.end();
            if (!cutAtWindowStart(full, start, from)
                    && !insideSpacedRun(full, start, end)
                    && acceptInWindow(full, joined, start, end, explicitPickupLabel)) {
                found = joined;
            }
        }
        if (found != null) {
            return found;
        }
        Matcher m = CODE_TOKEN.matcher(window);
        while (m.find()) {
            int start = from + m.start(1);
            int end = from + m.end(1);
            String value = tidy(m.group(1));
            // 窗口开头正好落在一条码的中间：「…168-1-7279」只截到「7279」，
            // 它本身长得像四位码，但前面的横杠说明这只是碎片
            if (cutAtWindowStart(full, start, from)
                    || value.matches("\\d+[A-Z]+")) {
                continue;
            }
            if (acceptInWindow(full, value, start, end, explicitPickupLabel)) {
                found = value;
            }
        }
        return found;
    }

    /** 窗口起点切进了一条码：前一个字符还是字母数字或横杠 */
    private static boolean cutAtWindowStart(String full, int start, int windowFrom) {
        return start == windowFrom && windowFrom > 0
                && isAsciiCodeChar(full.charAt(windowFrom - 1));
    }

    /** 窗口终点切进了一条码：后一个字符还是字母数字或横杠 */
    private static boolean cutAtWindowEnd(String full, int end, int windowTo) {
        return end == windowTo && windowTo < full.length()
                && isAsciiCodeChar(full.charAt(windowTo));
    }

    private static boolean isAsciiCodeChar(char c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z')
                || (c >= 'a' && c <= 'z') || c == '-';
    }

    /** 空格分段的柜机码：47 29 61 / 1234 5678 90 */
    private static final Pattern SPACED_CODE = Pattern.compile(
            "(?<![0-9A-Za-z-])(\\d{1,4})[ \\t]+(\\d{1,4})[ \\t]+(\\d{1,4})(?![0-9A-Za-z-])");

    /**
     * 这个「空格分段」只是长串里的一截吗。
     *
     * <p>短信里的运单号常被塞进零宽空格（`1​0​6​8​6​0​…`），normalize 会把零宽空格
     * 变成普通空格，于是整条运单号变成「1 0 6 8 6 0 6 1 1 3 2 2 2 2 0 3 8 3 3 2」。
     * SPACED_CODE 一眼就看上前三段，粘出「1-0-6」这种谁也不认识的假码。</p>
     *
     * <p>判据：命中段落的前面还接着「数字 + 空格」，或者后面还接着「空格 + 数字」，
     * 说明这只是一长串被空格切碎的数字，不是「47 29 61」那种干净的柜机码。</p>
     */
    private static boolean insideSpacedRun(String text, int start, int end) {
        if (start >= 2 && isDigit(text.charAt(start - 2)) && text.charAt(start - 1) == ' ') {
            return true;
        }
        return end + 1 < text.length() && isDigit(text.charAt(end + 1)) && text.charAt(end) == ' ';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * 标签窗口里的候选比裸码宽松：有标签兜底，1 位数字也收
     * （「取件码 7」这种极简柜机码），但仍然排掉门牌、掩码号码和时间。
     */
    private static boolean acceptInWindow(String window, String value, int start, int end) {
        return acceptInWindow(window, value, start, end, false);
    }

    private static boolean acceptInWindow(String window, String value, int start, int end,
                                          boolean explicitPickupLabel) {
        if (!isLabelPlausible(value)) {
            return false;
        }
        // 不带横杠的裸码必须够长：取件码最短也是三位（纯数字 4~8 位、或 8-6-9374 这种带横杠的）。
        // 一位两位的「4」「16」几乎一定是别的数字的碎片——短信详情页的日期
        // 「2025/11/4 下午4:16」就正好把 4 落在标签前面那 24 个字里，
        // 于是屏幕上多出来一个谁也不认识的码。这个门槛只加在没有横杠的值上，
        // 「8-6-9374」这类三段码不受影响。
        if (value.indexOf('-') < 0 && countDigits(value) < 3) {
            return false;
        }
        // 全同数字（888888）是 OCR 噪声形态，带标签的窗口路径同样不收
        if (allSameDigit(value)) {
            return false;
        }
        if (followedByUnit(window, end)) {
            return false;
        }
        if (looksLikeClock(window, start, end) || looksLikeDatePart(window, start, end)) {
            return false;
        }
        return !looksLikeNoise(window, value, start, end, explicitPickupLabel);
    }

    /** 值里有几位数字 */
    private static int countDigits(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                n++;
            }
        }
        return n;
    }

    /**
     * 挡掉日期碎片。
     *
     * <p>短信详情页顶上永远有一行「2025/11/4」或「2026-11-14」，这些数字挨着
     * 标签的窗口时会被当成码。判据是紧邻斜杠、点号或中文年月日——这些字符
     * 只会出现在日期里，不会出现在取件码里（取件码用横杠分段）。</p>
     */
    private static boolean looksLikeDatePart(String text, int start, int end) {
        for (int i = start - 1; i >= 0 && i >= start - 2; i--) {
            char c = text.charAt(i);
            if (c == '/' || c == '．' || c == '年' || c == '月' || c == '日') {
                return true;
            }
            if (c != '.' && c != ' ') {
                break;
            }
        }
        for (int i = end; i < text.length() && i < end + 2; i++) {
            char c = text.charAt(i);
            if (c == '/' || c == '．' || c == '年' || c == '月' || c == '日') {
                return true;
            }
            if (c != '.' && c != ' ') {
                break;
            }
        }
        return false;
    }

    /**
     * 挡掉时间：详情页上「2026-11-14 18:22」这类串里的 18 和 22 都长得像码。
     *
     * <p>判据是紧挨着冒号（「18:22」），或者紧跟在「点 / 时 / 分」前面。</p>
     */
    private static boolean looksLikeClock(String text, int start, int end) {
        if (start > 0 && text.charAt(start - 1) == ':') {
            return true;
        }
        if (end < text.length() && text.charAt(end) == ':') {
            return true;
        }
        if (end < text.length()) {
            char c = text.charAt(end);
            if (c == '时' || c == '分' || c == '点') {
                return true;
            }
        }
        return false;
    }

    private static void collect(List<Hit> hits, Matcher m, String text, int score) {
        while (m.find()) {
            String value = tidy(m.group(1));
            if (isPlausible(value) && !followedByUnit(text, m.end(1))
                    && !looksLikeNoise(text, value, m.start(1), m.end(1))) {
                hits.add(new Hit(value, score + scoreOf(value)));
            }
        }
    }

    /**
     * 挡掉「长得像码、其实是别的东西」的碎片。
     *
     * <p>淘宝/菜鸟详情页上常见两类误判：</p>
     * <ul>
     *   <li>时间戳里的 <code>11-14</code>（月-日）；</li>
     *   <li>隐私号 <code>86-157****0951</code> 被星号切断后剩下的 <code>86-157</code>。</li>
     * </ul>
     */
    private static boolean looksLikeNoise(String text, String value, int start, int end) {
        return looksLikeNoise(text, value, start, end, false);
    }

    private static boolean looksLikeNoise(String text, String value, int start, int end,
                                          boolean explicitPickupLabel) {
        // 「X8668」这类单字母+4位数字，几乎都是手机号掩码尾号 152****8668 被 OCR
        // 啃出来的残渣（相册里那张记录截屏就存了个假的 X8668）。
        // 真取件码要么纯数字、要么带横杠多段，单个字母贴四位数字只在掩码旁边出现。
        if (value.matches("[A-Za-z]\\d{3,5}") && value.indexOf('-') < 0) {
            int from = Math.max(0, start - 16);
            int to = Math.min(text.length(), end + 8);
            String around = text.substring(from, to);
            if (around.indexOf('*') >= 0 || around.indexOf('＊') >= 0
                    || around.contains("本人") || around.contains("尾号")
                    || around.contains("手机") || around.contains("号码")) {
                return true;
            }
        }
        if (start > 0 && isMask(text.charAt(start - 1))) {
            return true;
        }
        if (end < text.length() && isMask(text.charAt(end))) {
            return true;
        }
        // 手机尾号：「尾号 0951」里的 0951 和柜机的四位码一模一样，只能靠上下文分开
        if (behindPhoneContext(text, start)) {
            return true;
        }
        // 登录 / 支付验证码：文字层会把整列短信都读进来，其中一条「【TapTap】363984
        // （验证码用于登录）15分钟内有效」里的 363984 是纯数字、形状完全像个取件码。
        // 整屏里只要有「取餐/取件」这类词，三级兜底就会把它收进去。靠上下文里的
        // 「验证码 / 登录 / 如非本人 / 分钟内有效 / 动态密码」把这类数字挡掉。
        if (!explicitPickupLabel && aroundOtpContext(text, start, end)) {
            return true;
        }
        if (PHONE_FULL.matcher(value).matches()) {
            return true;
        }
        // 价钱、数量、时长：数字后面紧跟「元 / 满 / 减 / 分钟 / 积分」这类词
        if (end < text.length()) {
            String after = text.substring(end, Math.min(text.length(), end + 8));
            if (AMOUNT_AFTER.matcher(after).find() || TIME_AFTER.matcher(after).find()) {
                return true;
            }
        }
        if (value.indexOf('-') < 0) {
            return false;
        }
        // 带字母的两段式（MY-9424、SF123456）不是日期也不是掩码，别按位数挡掉。
        // 这条规则原本是给 11-14（日期）、86-157（隐私号半截）准备的，
        // 它们共同点是纯数字；一旦混进字母就说明是站点前缀 + 码，应当放行。
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                return false;
            }
        }
        String[] parts = value.split("-");
        if (parts.length == 2) {
            // 只挡真的日期（11-14、3-8）：两段都 ≤2 位且落在月/日范围内。
            // 以前这里是"总位数 ≤6 就挡"，把驿站最常见的两段码一起误杀了——
            // 极兔的「凭12-152到…取件」、淘宝的「取件码 12-60」都是两段式，
            // 位数不多，但它们不是日期。隐私号半截（86-157）那种由上面的
            // 掩码字符判断和「尾号 / 手机」上下文挡掉，不靠位数。
            return isMonthDay(parts[0], parts[1]);
        }
        return false;
    }

    /** 是不是「月-日」形状：两段都 ≤2 位，且月份 1~12、日期 1~31 */
    private static boolean isMonthDay(String month, String day) {
        if (month.length() > 2 || day.length() > 2) {
            return false;
        }
        try {
            int m = Integer.parseInt(month);
            int d = Integer.parseInt(day);
            return m >= 1 && m <= 12 && d >= 1 && d <= 31;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isMask(char c) {
        return c == '*' || c == '＊' || c == '×' || c == 'x' || c == 'X';
    }

    /**
     * 紧跟「号 / 栋 / 楼 / 室 / 单元 / 层」的，是门牌不是取件码。
     *
     * <p>「上街镇理工学生街16-62号妈妈驿站」里的 16-62 就靠这一条挡掉。</p>
     */
    private static boolean followedByUnit(String text, int end) {
        if (end < 0 || end >= text.length()) {
            return false;
        }
        char c = text.charAt(end);
        return c == '号' || c == '栋' || c == '幢' || c == '楼' || c == '室'
                || c == '层' || c == '座' || c == '单' || c == '米'
                || c == '#' || c == '＃';
    }

    /**
     * 码尾巴上粘着字母残渣。
     *
     * <p>取件码以数字为主，字母只会出现在前缀（「A-1234」「MY-9424」）或整段里
     * （「ABC-123」）。末段是纯字母的，基本都是相邻文字被 OCR 啃了一口：
     * 驿站取件页的「取件码 15-6-6004 照片」会被读成「15-6-6004-THR」。</p>
     *
     * <p>判据是「最后一个横杠后面全是字母」——真码的末段一定带数字。</p>
     */
    private static boolean endsWithLetterGarbage(String value) {
        int dash = value.lastIndexOf('-');
        if (dash < 0 || dash == value.length() - 1) {
            return false;
        }
        for (int i = dash + 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                return false;
            }
        }
        return true;
    }

    private static String tidy(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim().toUpperCase();
        // 丰巢式空格分段「47 29 61」：与 SPACED_CODE 同一约定，接成 47-29-61
        if (v.indexOf(' ') >= 0) {
            v = v.replace(' ', '-');
        }
        // 先剁掉尾巴上纯字母的那一段：驿站取件页「取件码 15-6-6004 照片」会被 OCR
        // 粘成「15-6-6004-THR」。真码末段一定带数字，所以剁掉不心疼，
        // 剩下的「15-6-6004」正是要找的码。
        while (true) {
            int dash = v.lastIndexOf('-');
            if (dash <= 0 || dash == v.length() - 1) {
                break;
            }
            boolean allLetters = true;
            for (int i = dash + 1; i < v.length(); i++) {
                char c = v.charAt(i);
                if (c >= '0' && c <= '9') {
                    allLetters = false;
                    break;
                }
            }
            if (!allLetters) {
                break;
            }
            v = v.substring(0, dash);
        }
        // 去掉首尾多余的横杠（「-1234」这种是分隔符不是码的一部分）
        while (v.startsWith("-")) {
            v = v.substring(1);
        }
        while (v.endsWith("-")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    private static int scoreOf(String value) {
        // 段数越多越像驿站码
        int dashes = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '-') {
                dashes++;
            }
        }
        return dashes * 6 + Math.min(value.replace("-", "").length(), 8);
    }

    /** 带标签的候选：1~16 位，至少一个数字（「取件码 7」要认） */
    private static boolean isLabelPlausible(String value) {
        if (value == null || value.length() < 1 || value.length() > 16) {
            return false;
        }
        if (DATE_LIKE.matcher(value).matches() || TOO_LONG.matcher(value).matches()) {
            return false;
        }
        if (endsWithLetterGarbage(value)) {
            return false;
        }
        int digits = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
            } else if (!(c >= 'A' && c <= 'Z') && c != '-') {
                return false;
            }
        }
        return digits >= 1;
    }

    /** 不带标签的候选：至少 3 位数字，字母不超过 3 个 */
    private static boolean isPlausible(String value) {
        if (value == null || value.length() < 3 || value.length() > 16) {
            return false;
        }
        if (DATE_LIKE.matcher(value).matches() || TOO_LONG.matcher(value).matches()) {
            return false;
        }
        if (looksLikeYear(value)) {
            return false;
        }
        int letters = 0;
        int digits = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
            } else if (c >= 'A' && c <= 'Z') {
                letters++;
            } else if (c != '-') {
                return false;
            }
        }
        return digits >= 3 && letters <= 3;
    }

    // ------------------------------------------------------- 手机尾号 / 年份 / 金额

    /**
     * 手机号后四位长得跟快递柜的纯数字码一模一样。
     *
     * <p>「尾号 0951」「您的手机 3846」这类句子里的四位数字不是取件码，
     * 真存下来用户到柜子前才发现开不了门。判据是有没有明确的人称/号码词
     * 紧跟其后（允许中间隔一个冒号或「是」）。</p>
     */
    private static final Pattern PHONE_CONTEXT = Pattern.compile(
            "(?:本人|手机|手机号|电话|联系电话|联系|收件人|收货人|机主|号码|尾号)"
                    + "\\s*[:：]?\\s*(?:是|为)?\\s*$");

    /** 独立成句的 11 位手机号（不是尾号，是整号） */
    private static final Pattern PHONE_FULL = Pattern.compile(
            "(?<![0-9])1[3-9]\\d{9}(?![0-9])");

    /**
     * 紧跟数字的是计量单位/金额词，说明这是个价钱或数量，不是码。
     *
     * <p>规则表里给的名单（ml / g / 元 / ¥ / 购 / 券 / 赢 / 送 / 补贴 / 减 / 满 / 起 /
     * 合计 / 实付）来自真实外卖与商城截图：那些页面上「32 元」「满 30 减 5」的
     * 数字和取餐码字号一样大。</p>
     */
    private static final Pattern AMOUNT_AFTER = Pattern.compile(
            "^[ \\t]*(?:ml|ML|g|G|元|¥|￥|购|券|赢|送|补贴|减|满|起|合计|实付|积分|ml)");

    /** 数字后面跟这些词，说明是时间/日期/距离，不是码 */
    private static final Pattern TIME_AFTER = Pattern.compile(
            "^[ \\t]*(?:分钟|小时|秒|天|日|号|月|年|点|时|分|积分|里程|米|公里|kg|克|km|KM|m|M)(?![A-Za-z])");

    /**
     * 候选前面是不是「尾号 / 手机」这类词。
     *
     * <p>只看紧邻的十来个字，不然一条短信里前面出现「请联系」、后面隔半屏的
     * 真取件码也会被一起毙掉。</p>
     */
    private static boolean behindPhoneContext(String text, int start) {
        int from = Math.max(0, start - 12);
        return PHONE_CONTEXT.matcher(text.substring(from, start)).find();
    }

    /** 登录/支付验证码这类词，出现在候选前后一段里就说明这串数字不是取件码 */
    private static final Pattern OTP_CONTEXT = Pattern.compile(
            "验证码|动态密码|校验码|登录|登陆|如非本人|非本人操作|分钟内有效|分钟内有效|"
                    + "有效期|请勿转发|切勿泄露|安全验证|身份验证|支付验证|短信验证码");

    /**
     * 英文短信里的验证码语境：<code>Your verification code is 363984</code>、
     * <code>Your one-time passcode: 482913</code>。
     *
     * <p>英文 OTP 短信的标签就是孤零零一个 <code>code</code>，中文词表一条都不命中，
     * 于是「code is 363984」被当成带标签的取件码直接入库。
     * 这里补上英文语境词，同时用 {@link #PICKUP_CONTEXT_EN} 把
     * <code>Your pickup code is 1234</code> 这类真取件短信捞回来。</p>
     *
     * <p>刻意不收裸 <code>code</code>：单看一个 code 分不清是取件还是登录，
     * 只有「code is / code:」这种成句用法才判 OTP。</p>
     */
    private static final Pattern OTP_CONTEXT_EN = Pattern.compile(
            "\\b(?:otp|one[\\s-]?time|verification|verify code|passcode|2fa|two[\\s-]?factor|"
                    + "security\\s+code|login|log[\\s-]?in|sign[\\s-]?in|do\\s+not\\s+share|"
                    + "never\\s+share|don'?t\\s+share|not\\s+you|code\\s+is|code\\s*[:：])",
            Pattern.CASE_INSENSITIVE);

    /**
     * 英文取件语境：出现这些词说明这条消息讲的是取包裹。
     *
     * <p>英文取件短信几乎都带 <code>pickup / parcel / locker / collection</code>，
     * 保住它们，才不会因为一句「Pickup code is 1234」被 OTP 词表误杀。</p>
     */
    private static final Pattern PICKUP_CONTEXT_EN = Pattern.compile(
            "\\b(?:pick[\\s-]?up|collection|collect|parcel|package|locker|courier|delivery|"
                    + "self[\\s-]?pickup|drop[\\s-]?off|parcel\\s+point|smart\\s+locker)",
            Pattern.CASE_INSENSITIVE);

    /**
     * 直接修饰 code 的英文 OTP 定语：<code>verification code</code>、
     * <code>one-time passcode</code>、<code>security code</code>。
     *
     * <p>这几个词一旦出现在 code 前面，不管同一条消息里有没有 parcel / locker，
     * 都按验证码处理——「您的包裹已到，验证码是…」这种混合短信就是这么写的。
     * 所以它排在 {@link #PICKUP_CONTEXT_EN} 豁免之前判。</p>
     */
    private static final Pattern OTP_MODIFIER_EN = Pattern.compile(
            "\\b(?:verification|verify|one[\\s-]?time|security|login|log[\\s-]?in|sign[\\s-]?in|"
                    + "otp|2fa|two[\\s-]?factor)",
            Pattern.CASE_INSENSITIVE);

    /**
     * 候选周围是不是在讲「验证码」。
     *
     * <p>文字层会把整列短信都读进来：一条「【TapTap】363984（验证码用于登录）」里的
     * 363984 是 6 位裸数字，形状完全像个取件码；只要这一屏别处有「取件」字样，
     * 三级兜底就会把它收进去。往前往后各看 16 个字，命中 OTP 词就判噪声。</p>
     *
     * <p>窗口刻意不大：一条真正的取件短信和旁边的验证码短信之间通常隔着日期行，
     * 16 个字不会把它们连起来，也就不会误伤真码。</p>
     */
    private static boolean aroundOtpContext(String text, int start, int end) {
        int from = Math.max(0, start - 16);
        int to = Math.min(text.length(), end + 16);
        String window = text.substring(from, to);
        // 中文词表按 16 字窗口判：中文信息密度高，16 字已经跨句了
        if (OTP_CONTEXT.matcher(window).find()) {
            return true;
        }
        // 英文用更宽的窗口：单词长、句子也长，「locker 12. code is 482913」的
        // locker 正好被 16 字窗口切掉半个词，取件豁免就会失效。
        int wideFrom = Math.max(0, start - 48);
        int wideTo = Math.min(text.length(), end + 48);
        String wide = text.substring(wideFrom, wideTo);
        // 定语优先：「verification code」写在哪儿都是验证码，哪怕同句提到 parcel
        if (OTP_MODIFIER_EN.matcher(wide).find()) {
            return true;
        }
        if (PICKUP_CONTEXT_EN.matcher(wide).find()) {
            return false;
        }
        return OTP_CONTEXT_EN.matcher(window).find();
    }

    /** 这个标签本身是不是「验证码」语境（词表里的「验证码 / 密码」是给取餐码兜底的） */
    private static boolean isOtpLabel(String text, int start, int end) {
        String word = text.substring(start, end);
        if (word.indexOf("验证码") >= 0 || word.indexOf("动态密码") >= 0
                || word.indexOf("校验码") >= 0 || word.indexOf("密码") >= 0) {
            return true;
        }
        // 英文标签 code / password 本身不分场景，只能看周围：
        // 「Verification code is 363984」→ OTP；「Pickup code: 1234」→ 取件。
        // 窗口给到 48 字，因为英文句子长，OTP 词常被 16 字窗口切掉半个词。
        if (word.equalsIgnoreCase("code") || word.equalsIgnoreCase("password")
                || word.equalsIgnoreCase("passcode") || word.equalsIgnoreCase("pin")) {
            // 定语优先：「verification code」「one-time passcode」这种，
            // 就算同一条消息提到 parcel 也还是验证码
            int left = Math.max(0, start - 24);
            if (OTP_MODIFIER_EN.matcher(text.substring(left, start)).find()) {
                return true;
            }
            int from = Math.max(0, start - 48);
            int to = Math.min(text.length(), end + 48);
            String around = text.substring(from, to);
            if (PICKUP_CONTEXT_EN.matcher(around).find()) {
                return false;
            }
            return OTP_CONTEXT_EN.matcher(around).find();
        }
        // 标签后紧跟「用于登录 / 分钟内有效 / 如非本人」也说明是登录验证码
        int to = Math.min(text.length(), end + 12);
        String after = text.substring(end, to);
        if (OTP_CONTEXT.matcher(after).find()) {
            return true;
        }
        return OTP_CONTEXT_EN.matcher(after).find();
    }

    /**
     * 运营商官方短信号码：10086 发的「工单号 / 业务编号」不是取件码。
     * 只挡官方短号，不碰 106 通道——大量真实快递通知就是 106 发出来的。
     */
    public static boolean isCarrierSender(String sender) {
        if (sender == null) {
            return false;
        }
        String s = sender.trim();
        if (s.startsWith("+86")) {
            s = s.substring(3);
        }
        return s.equals("10086") || s.equals("10085") || s.equals("10010")
                || s.equals("10000") || s.equals("10001");
    }
}
