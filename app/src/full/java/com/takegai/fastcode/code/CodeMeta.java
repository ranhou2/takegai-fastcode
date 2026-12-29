package com.takegai.fastcode.code;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从取件短信里认出「哪家快递」和「去哪儿取」。
 *
 * <p>两块信息都只用来给记录加一行说明，认错也不影响功能，所以规则写得宽松：
 * 快递公司靠关键词表，取件点靠「驿站 / 快递柜 / X号柜 / 地址：」这些尾巴。</p>
 */
public final class CodeMeta {

    private CodeMeta() {
    }

    /** 快递公司关键词表，靠前的优先（顺丰和丰网是同一家，别拆开） */
    private static final String[][] COURIERS = {
            {"顺丰", "顺丰"},
            {"丰网", "丰网速运"},
            {"中通", "中通"},
            {"ZTO", "中通"},
            {"圆通", "圆通"},
            {"YTO", "圆通"},
            {"申通", "申通"},
            {"STO", "申通"},
            {"韵达", "韵达"},
            {"YUNDA", "韵达"},
            {"极兔", "极兔"},
            {"J&T", "极兔"},
            {"邮政", "中国邮政"},
            {"EMS", "EMS"},
            {"京东", "京东物流"},
            {"德邦", "德邦"},
            {"百世", "百世"},
            {"天天", "天天快递"},
            {"宅急送", "宅急送"},
            {"丹鸟", "菜鸟直送"},
            {"苏宁", "苏宁"},
            {"安能", "安能"},
            {"优速", "优速"},
            {"跨越", "跨越速运"},
            {"闪送", "闪送"},
            // 规则表 brands.express 里补的：驿站、丰巢、包裹这些是「谁在代收」，
            // 不是快递公司名，但对用户来说同样有用，当品牌记下来
            {"驿站", "驿站代收"},
            {"丰巢", "丰巢"},
            {"兔喜", "兔喜生活"},
            {"菜鸟", "菜鸟"}
    };

    /**
     * 餐饮 / 饮品品牌，取餐码场景下当「商家」记。
     *
     * <p>来自 recognition_rules.json 的 brands.drink 与 brands.food 两段——
     * 用户取奶茶/咖啡时，记录里写「瑞幸」比写「取餐码」有用得多。
     * 顺序仍然长的在前（「奈雪的茶」别被「奈雪」先吃掉）。</p>
     */
    private static final String[] FOOD_BRANDS = {
            "星巴克", "STARBUCKS", "瑞幸", "LUCKIN", "库迪", "幸运咖", "蜜雪冰城", "古茗",
            "茶百道", "沪上阿姨", "甜啦啦", "霸王茶姬", "CoCo", "一点点", "书亦烧仙草",
            "喜茶", "HEYTEA", "奈雪的茶", "奈雪", "Manner", "Tims", "700CC", "鲜果时间",
            "快乐柠檬", "7分甜", "一只酸奶牛", "茶颜悦色",
            "麦当劳", "MCDONALDS", "肯德基", "KFC", "汉堡王", "塔斯汀", "老乡鸡", "华莱士"
    };

    /**
     * 站点 / 柜机的后缀词。
     *
     * <p>各家品牌名一样长，正则里长的要排在短的前面（Java 是左优先匹配）：
     * 「菜鸟驿站」必须先于「驿站」，否则只能截到后两个字。</p>
     */
    private static final String PLACE_SUFFIX =
            "(?:菜鸟驿站|中邮驿站|顺丰驿站|京东快递柜|邮政驿站|快宝驿站|小兵驿站|妈妈驿站|格格货栈"
                    + "|丰巢柜|丰巢|速递易|近邻宝|易邮柜|云柜|熊猫快收|兔喜生活|驿收发|妈妈快收"
                    + "|快递柜|智能柜|自提柜|驿站|代收点|服务站|服务点|网点|便利店|超市|门卫|物业|收发室"
                    // 规则表 pickup_location.target_keywords 补的：门面、邮政大厅、大厅、代点、快递站、菜鸟站
                    + "|菜鸟驿|菜鸟站|快递站|代点|门面|邮政大厅|大厅"
                     // 菜鸟「待取」页门店名：梧桐里3号楼店 / 10号楼店，长词在前（左优先）
                     // 不收单字「店」，否则「瓦浦旗舰店」这类商品名会被当成取件点
                     + "|号楼店|号店|楼店)";

    /**
     * 取件地点：带「请到 / 请至 / 前往」的完整句子最可信。
     *
     * <p>动词表来自 recognition_rules.json 的 pickup_location.start_keywords：
     * 「您的包裹已到XX驿站」「已在XX驿站」「送至XX」都要能认出来。
     * 长词必须排在短词前面（Java 左优先），否则「已到」只会截到「到」之后的字。</p>
     */
    private static final Pattern PLACE_VERB = Pattern.compile(
            "(?:请前往|请到|请至|已到|已至|到达|到了|送到了|送至|送到|派送至|配送至|前往|在|于|到|至)"
                    + "\\s*([\\u4e00-\\u9fa5A-Za-z0-9（）()·\\-]{2,26}" + PLACE_SUFFIX + ")");

    /**
     * 「包裹已到万睿综合大楼重庆鸡公煲(5号柜)」这类：站点名本身没有「驿站 / 快递柜」
     * 后缀，柜号写在括号里。妈妈驿站、兔喜等柜机短信常这么写，光靠后缀规则会
     * 只抓到抬头的「妈妈驿站」，把真正的网点和柜号丢掉。
     */
    private static final Pattern PLACE_BOX = Pattern.compile(
            "(?:请前往|请到|请至|已到|已至|到达|到了|送到了|送至|送到|派送至|配送至|前往|在|于|到|至)"
                    + "\\s*([\\u4e00-\\u9fa5A-Za-z0-9（）()·\\-]{2,26}"
                    + "[（(]\\s*\\d{1,2}\\s*号柜\\s*[）)])");

    /** 没有动词时，直接找以「驿站 / 快递柜 / 丰巢」结尾的地名 */
    private static final Pattern PLACE_NAME = Pattern.compile(
            "(?:^|[\\s，,。；;、])([\\u4e00-\\u9fa5A-Za-z0-9（）()·\\-]{2,26}"
                    + PLACE_SUFFIX + ")");

    /** 明确的地址行。冒号可能被读屏/短信省略，只留一个空格甚至直接连着写 */
    private static final Pattern PLACE_ADDR = Pattern.compile(
            // 地址里允许有空格：读屏常把「郑州兰寨新城 5 号楼店」拆成三段，
            // 以前遇到空格就停，站点名会被截成「郑州兰寨新城」
            "(?:取件地址|取件点|地址|地点)\\s*[:：]?\\s*([^\\n。；;]{3,32})");

    /** 柜格号，例如「3号柜」「12号柜」 */
    private static final Pattern CABINET = Pattern.compile("(\\d{1,2}\\s*号柜)");

    /** 「收货地址：xxx」这种显式标注 */
    private static final Pattern ADDR_LABEL = Pattern.compile(
            // 「取件地址 / 自提地址」是驿站的地址，不是用户的收货地址，
            // 以前裸的「地址」会把它也匹配进来，列表里就多出一行和站点名打架的地址
            "(?<!取件)(?<!取货)(?<!取餐)(?<!自提)(?<!代收)"
                    + "(?:收货地址|收件地址|派送地址|配送地址|地址|送至|送到|派送至|配送至)"
                    + "\\s*[:：]?\\s*([^\\n。；;]{4,60})");

    /** 省 + 市 + 区/县 的完整地址，不需要任何标注也能认出来 */
    private static final Pattern ADDR_FULL = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,8}(?:省|自治区|特别行政区)"
                    + "[\\u4e00-\\u9fa5]{2,12}(?:市|自治州|地区)"
                    + "[\\u4e00-\\u9fa5]{2,12}(?:区|县|市|旗)"
                    + "[\\u4e00-\\u9fa5A-Za-z0-9#号栋室楼层\\-]{0,30})");

    /** 只有「XX市 XX区」的短地址（短信里常把省省掉） */
    private static final Pattern ADDR_CITY = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,8}市[\\u4e00-\\u9fa5]{2,12}(?:区|县)"
                    + "[\\u4e00-\\u9fa5A-Za-z0-9#号栋室楼层\\-]{0,30})");

    /** 地址后面常跟着这些词，截断掉 */
    private static final Pattern ADDR_TAIL = Pattern.compile(
            "(取件码|取货码|取餐码|提货码|验证码|手机号|电话|联系电话|营业时间).*$");

    /** 认快递公司，认不出返回空串 */
    public static String courier(String raw) {
        String text = CodeExtractor.normalize(raw);
        if (text.length() == 0) {
            return "";
        }
        String upper = text.toUpperCase(java.util.Locale.CHINA);
        for (String[] row : COURIERS) {
            String key = row[0];
            boolean hit = key.equals("EMS") || key.equals("J&T")
                    ? upper.contains(key)
                    : text.contains(key);
            if (hit) {
                return row[1];
            }
        }
        return brand(text);
    }

    /**
     * 读屏专用：按「离这条码最近」认公司。
     *
     * <p>老版 courier(raw) 按表序遍历，只要上下文里同时有「圆通」和「顺丰」，
     * 表序靠前的顺丰永远赢——一条码的窗口跨到隔壁卡片时就被贴错名，
     * 还会把两家的字串成「圆通顺丰」。这里给所有关键词打分：出现位置离码越近越优先，
     * 一次只返回一个公司，绝不再拼。</p>
     */
    public static String courier(String raw, String code) {
        if (code == null || code.length() == 0) {
            return courier(raw);
        }
        String text = CodeExtractor.normalize(raw);
        if (text.length() == 0) {
            return "";
        }
        String needle = code.replace("-", "").replaceAll("[^0-9A-Za-z]", "");
        // 公司词和码必须在同一套坐标系里量距离：flat 是去掉横杠的文本，码在 flat 上定位。
        // 以前公司词到带横杠的原文本上找，坐标差几个横杠的偏移——
        // 「4-4-8888 圆通」里圆通被推远，上一条码的「中通」反而更近，就串名了
        String flat = text.replace("-", "");
        String upperFlat = flat.toUpperCase(java.util.Locale.CHINA);
        int center = upperFlat.indexOf(needle.toUpperCase(java.util.Locale.CHINA));
        if (center < 0) {
            return courier(raw);
        }
        int codeStart = center;
        int codeEnd = center + needle.length();

        // 归属判定：品牌词必须「紧贴」这条码（间隙 ≤2 字符）才算数。
        // 一行写多条码时（「中通 3-3-7777 圆通 4-4-8888」），圆通同时贴着上一条的
        // 尾部和自己的头部——按短信排版惯例（品牌在前），夹在两条码中间的词归下一条：
        // 本条的后缀候选如果后面紧跟着另一条码，就作废
        String adjacentBest = "";
        int adjacentGap = Integer.MAX_VALUE;
        int adjacentLen = 0;
        String adjacentKey = "";
        int adjacentAt = -1;
        String nearestBest = "";
        int nearestDist = Integer.MAX_VALUE;
        int nearestLen = 0;
        // 真正的承运方：驿站 / 菜鸟 / 丰巢只是「哪里取」，不能当快递公司。
        // 菜鸟短信是「【菜鸟驿站】…申通快递…取件码 12-4-6011」：离码最近的是
        // 「菜鸟驿站」，但承运方是更远一点的「申通快递」，所以要单独留一个真人候选。
        String nearestReal = "";
        int nearestRealDist = Integer.MAX_VALUE;
        int nearestRealLen = 0;
        for (String[] row : COURIERS) {
            String key = row[0];
            boolean pickup = isPickupKey(key);
            boolean ascii = key.equals("EMS") || key.equals("J&T");
            String hay = ascii ? upperFlat : flat;
            int from = 0;
            while (true) {
                int at = hay.indexOf(key, from);
                if (at < 0) {
                    break;
                }
                from = at + 1;
                int wordEnd = at + key.length();
                if (at >= codeStart && wordEnd <= codeEnd) {
                    continue;
                }
                if (at < codeStart || at >= codeEnd) {
                    // 兜底用的「就近」候选：词中心到码中心（flat 坐标系）
                    int dist = Math.abs(at + key.length() / 2
                            - (codeStart + needle.length() / 2));
                    if (!pickup && (dist < nearestRealDist
                            || (dist == nearestRealDist && key.length() > nearestRealLen))) {
                        nearestRealDist = dist;
                        nearestReal = row[1];
                        nearestRealLen = key.length();
                    }
                    if (dist < nearestDist
                            || (dist == nearestDist && key.length() > nearestLen)) {
                        nearestDist = dist;
                        nearestBest = row[1];
                        nearestLen = key.length();
                    }
                }
                boolean prefix = wordEnd <= codeStart;
                boolean suffix = at >= codeEnd;
                if (!prefix && !suffix) {
                    continue;
                }
                int gap = prefix ? codeStart - wordEnd : at - codeEnd;
                if (gap > 2) {
                    continue;
                }
                if (suffix && startsAnotherCode(flat, wordEnd)) {
                    continue;
                }
                if (gap < adjacentGap
                        || (gap == adjacentGap && key.length() > adjacentLen)) {
                    adjacentGap = gap;
                    adjacentBest = row[1];
                    adjacentLen = key.length();
                    adjacentKey = key;
                    adjacentAt = at;
                }
            }
        }
        if (adjacentBest.length() > 0) {
            // 紧贴的品牌是驿站/代收点这类「地点词」时，真正的承运方在发件商标签里；
            // 标签也是驿站，就不把驿站写成快递公司，继续往下找附近的真快递。
            if (isPickupKey(adjacentKey)) {
                String tag = raw == null ? "" : senderTagCourier(raw);
                if (tag.length() > 0) {
                    return tag;
                }
            } else {
                // 紧挨的品牌链（「圆通顺丰驿站」）：后面还是正经快递公司就归它，
                // 碰到地点词就停——驿站是站点名，不是下一家公司
                String owner = adjacentBest;
                int cursor = adjacentAt + adjacentKey.length();
                while (true) {
                    String nextKey = nextCourierKey(flat, cursor);
                    if (nextKey == null || isPickupKey(nextKey)) {
                        break;
                    }
                    owner = courierValueOf(nextKey);
                    cursor += nextKey.length();
                }
                return owner;
            }
        }
        // 没有紧贴的品牌：找发件商标签「【中通快递】」——它对整条短信的码都生效
        if (raw != null) {
            String tag = senderTagCourier(raw);
            if (tag.length() > 0) {
                return tag;
            }
        }
        if (nearestReal.length() > 0) {
            return nearestReal;
        }
        if (nearestBest.length() > 0) {
            return nearestBest;
        }
        return brand(text);
    }

    /** 驿站 / 代收点这类词：它们是「哪里取」，不是「谁家的件」 */
    private static boolean isPickupKey(String key) {
        return key.equals("驿站") || key.equals("菜鸟") || key.equals("丰巢")
                || key.equals("兔喜");
    }

    private static String courierValueOf(String key) {
        for (String[] row : COURIERS) {
            if (row[0].equals(key)) {
                return row[1];
            }
        }
        return key;
    }

    /** 从 cursor 起 ≤2 个字符处开始的下一个品牌词，没有返回 null */
    private static String nextCourierKey(String flat, int cursor) {
        String best = null;
        int bestAt = Integer.MAX_VALUE;
        for (String[] row : COURIERS) {
            int at = flat.indexOf(row[0], cursor);
            if (at >= cursor && at - cursor <= 2 && at < bestAt) {
                bestAt = at;
                best = row[0];
            }
        }
        return best;
    }

    /** 发件商标签「【中通快递】」里的快递公司，没有返回空串 */
    private static String senderTagCourier(String raw) {
        if (raw == null) {
            return "";
        }
        java.util.regex.Matcher tag = java.util.regex.Pattern
                .compile("【([^】]{1,24})】").matcher(raw);
        if (!tag.find()) {
            return "";
        }
        String head = tag.group(1);
        for (String[] row : COURIERS) {
            if (head.contains(row[0]) && !isPickupKey(row[0])) {
                return row[1];
            }
        }
        return "";
    }

    /** 词尾往后 ≤2 个字符处是不是另一条码的开头：是，则这个词属于下一条码的前缀 */
    private static boolean startsAnotherCode(String flat, int from) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[0-9A-Za-z]{3,10}").matcher(flat);
        if (!m.find(from)) {
            return false;
        }
        if (m.start() - from > 2) {
            return false;
        }
        String token = m.group();
        return token.matches("[0-9]{3,8}")
                || token.matches("[0-9A-Za-z]{1,4}[0-9]{3,6}");
    }

    /** 地名里连着出现两家快递时，只留靠后那家（「圆通顺丰驿站」→「顺丰驿站」） */
    private static String cutExtraBrand(String value) {
        int firstAt = -1, firstEnd = -1;
        String firstKey = "";
        for (String[] row : COURIERS) {
            String key = row[0];
            if (key.equals("驿站") || key.equals("菜鸟") || key.equals("丰巢")
                    || key.equals("兔喜")) {
                continue;
            }
            int at = value.indexOf(key);
            if (at >= 0 && (firstAt < 0 || at < firstAt)) {
                firstAt = at;
                firstEnd = at + key.length();
                firstKey = key;
            }
        }
        if (firstAt < 0) {
            return value;
        }
        for (String[] row : COURIERS) {
            String key = row[0];
            if (key.equals(firstKey) || key.equals("驿站") || key.equals("菜鸟")
                    || key.equals("丰巢") || key.equals("兔喜")) {
                continue;
            }
            int at = value.indexOf(key, firstEnd);
            // 两家挨着（「圆通顺丰」）才算串名；隔着小区名的是正常复合地名，别动
            if (at >= firstEnd && at - firstEnd <= 2) {
                return value.substring(at);
            }
        }
        return value;
    }

    /**
     * 快递公司两字简称，给小组件格子用：极兔 / 圆通 / 邮政 / 京东…
     *
     * <p>courier() 存的是展示用全名（中国邮政、京东物流、菜鸟直送…），格子空间小放不下。
     * 已知的全名显式映射成两字；没收录的取前两个字；认不出（courier 为空）返回空串，
     * 由调用方决定显示什么占位。</p>
     */
    public static String courierShort(String courier) {
        if (courier == null || courier.length() == 0) {
            return "";
        }
        String s = courier.trim();
        if (s.length() <= 2) {
            return s;
        }
        if (s.startsWith("中国邮政") || s.startsWith("邮政")) {
            return "邮政";
        }
        if (s.startsWith("京东")) {
            return "京东";
        }
        if (s.startsWith("菜鸟")) {
            return "菜鸟";
        }
        if (s.startsWith("丰网")) {
            return "丰网";
        }
        if (s.startsWith("天天")) {
            return "天天";
        }
        if (s.startsWith("跨越")) {
            return "跨越";
        }
        if (s.startsWith("宅急送")) {
            return "宅急";
        }
        // EMS / J&T 这类拉丁字母：原样返回，不硬截成两个字
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                ascii = false;
                break;
            }
        }
        return ascii ? s : s.substring(0, 2);
    }

    /**
     * 认餐饮/饮品品牌（星巴克、瑞幸、蜜雪冰城…）。
     *
     * <p>只在没有快递公司时才轮到这里：一条短信里同时出现「中通」和「蜜雪冰城」时，
     * 外面那个是取件码的承运方，品牌名更可能是短信里的广告，不能替掉快递公司。</p>
     */
    private static String brand(String text) {
        String upper = text.toUpperCase(java.util.Locale.CHINA);
        for (int i = 0; i < FOOD_BRANDS.length; i++) {
            String name = FOOD_BRANDS[i];
            boolean ascii = true;
            for (int k = 0; k < name.length(); k++) {
                char c = name.charAt(k);
                if (c > 127) {
                    ascii = false;
                    break;
                }
            }
            if (ascii ? upper.contains(name.toUpperCase(java.util.Locale.CHINA)) : text.contains(name)) {
                return name;
            }
        }
        return "";
    }

    /**
     * 认取件地点：优先「请到 XX 驿站」，其次「XX 驿站」这种地名，最后看「地址：」。
     * 找到地名后再补一个「X号柜」，拼成「XX驿站 3号柜」。
     */
    public static String place(String raw) {
        String text = CodeExtractor.normalize(raw);
        if (text.length() == 0) {
            return "";
        }
        String base = "";
        // 带「取件地址 / 地址」标注的那一行最可信，先看它：
        // 聊天气泡里通常先出现「菜鸟驿站」标题，再写「取件地址：威职菜鸟驿站」，
        // 先跑地名规则只会截到标题上的「菜鸟驿站」，把「威职」丢掉。
        Matcher m = PLACE_ADDR.matcher(text);
        if (m.find()) {
            base = clean(m.group(1));
        }
        if (base.length() == 0) {
            m = PLACE_VERB.matcher(text);
            if (m.find()) {
                base = clean(m.group(1));
            }
        }
        if (base.length() == 0) {
            m = PLACE_BOX.matcher(text);
            if (m.find()) {
                base = clean(m.group(1));
            }
        }
        if (base.length() == 0) {
            m = PLACE_NAME.matcher(text);
            if (m.find()) {
                base = clean(m.group(1));
            }
        }
        // 读屏会在汉字和数字之间插空格：「兰寨新城 5 号楼店」→「兰寨新城5号楼店」。
        // 只收汉字/数字之间的，英文单词之间的空格不动。
        if (base.length() > 0) {
            base = base.replaceAll("(?<=[\\u4e00-\\u9fa5])\\s+(?=\\d)", "")
                    .replaceAll("(?<=\\d)\\s+(?=[\\u4e00-\\u9fa5])", "");
        }
        Matcher cabinet = CABINET.matcher(text);
        if (cabinet.find()) {
            String box = cabinet.group(1).replace(" ", "");
            if (base.length() == 0) {
                return box;
            }
            if (!base.contains(box)) {
                return base + " " + box;
            }
        }
        return base;
    }

    /**
     * 地点后面紧跟这些词，说明地名到此为止。
     *
     * <p>来自规则表 pickup_location.stop_keywords：短信常写成
     * 「已到XX驿站领取，取件码 1234」，不截的话地点会变成「XX驿站领取」。</p>
     */
    private static final Pattern PLACE_STOP = Pattern.compile(
            "领取|取件|取货|查看|请凭|靖凭|如有|取您的|复制|营业时间|电话.*$");

    /** 去掉两边多余的标点和空白，太长就截断 */
    /**
     * 地名前面粘着的动词残渣。
     *
     * <p>淘宝那屏写的是「已放入菜鸟驿站」，「放入」不在动词表里，PLACE_NAME 于是把
     * 整个「已放入菜鸟驿站」当地名抓走了，列表里就显示成「已放入菜鸟驿站」而不是
     * 「菜鸟驿站」。动词表再怎么补也追不上各家的说法，所以这里统一把开头那几个
     * 动词字剥掉。</p>
     */
    private static final Pattern PLACE_LEAD = Pattern.compile(
            "^(?:已放入|已放至|已投放|放入|放至|投放|已到达|已到|已至|到达|到了|送至|送到"
                    + "|派送至|配送至|请前往|请到|请至|前往|在|于|至|到)");

    /**
     * 地名前面粘着的取件码。
     *
     * <p>分享进来的文字常常是「取件码 7-5-4321 幸福小区2栋菜鸟驿站」，中间没有逗号，
     * PLACE_NAME 会从码值开始一路抓到「驿站」，结果列表里显示成
     * 「7-5-4321幸福小区2栋菜鸟驿站」，码值重复一遍。这里把开头这种
     * 「数字-数字-数字」的码剥掉。要求至少两个横杠，避免误伤「3-2栋」这种门牌。</p>
     */
    private static final Pattern PLACE_CODE_LEAD = Pattern.compile(
            "(?i)^(?:[0-9A-Z]{1,4}\\s*-\\s*){2,3}[0-9A-Z]{1,6}\\s*");

    private static String clean(String value) {
        String out = value == null ? "" : value.trim();
        out = cutExtraBrand(out);
        // 先剥掉开头粘着的码值（「7-5-4321幸福小区2栋菜鸟驿站」→「幸福小区2栋菜鸟驿站」）
        Matcher codeLead = PLACE_CODE_LEAD.matcher(out);
        if (codeLead.find() && codeLead.end() < out.length()) {
            String stripped = out.substring(codeLead.end()).trim();
            if (stripped.length() >= 2) {
                out = stripped;
            }
        }
        // 再把开头粘着的动词剥掉（「已放入菜鸟驿站」→「菜鸟驿站」）
        Matcher lead = PLACE_LEAD.matcher(out);
        if (lead.find() && lead.end() < out.length()) {
            String stripped = out.substring(lead.end());
            // 剥完至少还剩两个字，否则说明这串本身就是个动词，别动它
            if (stripped.trim().length() >= 2) {
                out = stripped.trim();
            }
        }
        // 再在地名该结束的地方截断
        Matcher stop = PLACE_STOP.matcher(out);
        if (stop.find() && stop.start() > 0) {
            out = out.substring(0, stop.start());
        }
        while (out.length() > 0) {
            char c = out.charAt(0);
            if (c == '：' || c == ':' || c == '，' || c == ',' || c == '。' || c == ' ') {
                out = out.substring(1);
            } else {
                break;
            }
        }
        while (out.length() > 0) {
            char c = out.charAt(out.length() - 1);
            if (c == '，' || c == ',' || c == '。' || c == ' ' || c == '请') {
                out = out.substring(0, out.length() - 1);
            } else {
                break;
            }
        }
        if (out.length() > 28) {
            out = out.substring(0, 28);
        }
        return out;
    }

    /** 「快递单号：SF123…」这类明确标注的单号 */
    private static final Pattern TRACK_LABEL = Pattern.compile(
            "(?:快递单号|运单号|运单编号|物流单号|物流编号|快递编号|包裹单号"
                    + "|tracking\\s*(?:no\\.?|number)?|waybill\\s*(?:no\\.?)?)"
                    + "\\s*[：:]?\\s*([A-Za-z0-9-]{8,32})",
            Pattern.CASE_INSENSITIVE);

    /** 带承运商前缀的单号：SF / YT / ZTO / STO / YD / JT / JD / EMS … */
    private static final Pattern TRACK_PREFIX = Pattern.compile(
            "(?<![0-9A-Za-z])((?:YUNDA|HTKY|ZTO|STO|EMS|DPK|DBL|SF|YT|YD|JT|JD)"
                    + "[0-9]{8,20})(?![0-9A-Za-z])",
            Pattern.CASE_INSENSITIVE);

    /** 万国邮联 S10 单号：两位字母 + 9 位数字 + 两位国家字母 */
    private static final Pattern TRACK_S10 = Pattern.compile(
            "(?<![0-9A-Za-z])([A-Za-z]{2}\\d{9}[A-Za-z]{2})(?![0-9A-Za-z])");

    /** 纯数字单号（中通 75/78、申通 77/88、韵达 43/46 等） */
    private static final Pattern TRACK_NUM = Pattern.compile(
            "(?<![0-9A-Za-z-])(\\d{12,15})(?![0-9A-Za-z-])");

    /**
     * 认快递单号。
     *
     * <p>只在三种情况下认：明确写了「运单号 / 快递单号」、带承运商前缀（SF/YT/JT…）、
     * 或是 S10 国际单号。纯数字单号必须同时提到快递公司才收，否则手机号、订单号、
     * 金额都可能被当成单号——认错不如不认。</p>
     */
    public static String tracking(String raw) {
        String text = CodeExtractor.normalize(raw);
        if (text.length() == 0) {
            return "";
        }
        Matcher m = TRACK_LABEL.matcher(text);
        if (m.find()) {
            String value = m.group(1).replace("-", "")
                    .toUpperCase(java.util.Locale.CHINA);
            if (value.length() >= 8 && value.length() <= 30) {
                return value;
            }
        }
        m = TRACK_S10.matcher(text);
        if (m.find()) {
            return m.group(1).toUpperCase(java.util.Locale.CHINA);
        }
        m = TRACK_PREFIX.matcher(text);
        if (m.find()) {
            return m.group(1).toUpperCase(java.util.Locale.CHINA);
        }
        // 纯数字单号：没有公司名就宁可不认
        if (courier(text).length() > 0) {
            m = TRACK_NUM.matcher(text);
            while (m.find()) {
                String value = m.group(1);
                if (isPhoneLike(value) || text.contains("取件码" + value)
                        || text.contains("取件号" + value)) {
                    continue;
                }
                return value;
            }
        }
        return "";
    }

    /** 单号前缀 → 快递公司；认不出返回空串 */
    public static String courierFromTracking(String tracking) {
        if (tracking == null || tracking.length() < 4) {
            return "";
        }
        String value = tracking.toUpperCase(java.util.Locale.CHINA);
        if (value.startsWith("SF")) {
            return "顺丰";
        }
        if (value.startsWith("YT")) {
            return "圆通";
        }
        if (value.startsWith("ZTO")) {
            return "中通";
        }
        if (value.startsWith("STO")) {
            return "申通";
        }
        if (value.startsWith("YD") || value.startsWith("YUNDA")) {
            return "韵达";
        }
        if (value.startsWith("JT")) {
            return "极兔";
        }
        if (value.startsWith("JD")) {
            return "京东物流";
        }
        if (value.startsWith("EMS")) {
            return "EMS";
        }
        if (value.startsWith("DPK") || value.startsWith("DBL")) {
            return "德邦";
        }
        if (value.startsWith("HTKY")) {
            return "百世";
        }
        if (value.matches("[A-Z]{2}\\d{9}CN")) {
            return "中国邮政";
        }
        return "";
    }

    /** 11 位手机号不可能是运单号 */
    private static boolean isPhoneLike(String value) {
        return value.length() == 11 && value.charAt(0) == '1';
    }

    /**
     * 认收货地址。
     *
     * <p>三级匹配：「地址：」这类标注 → 省市区完整地址 → 只有市区的短地址。
     * 认出来的地址会在「取件码 / 验证码」这些词处截断，避免把整条短信都塞进来。</p>
     */
    public static String address(String raw) {
        String text = CodeExtractor.normalize(raw);
        if (text.length() == 0) {
            return "";
        }
        String hit = "";
        Matcher m = ADDR_LABEL.matcher(text);
        if (m.find()) {
            hit = m.group(1);
        }
        if (hit.length() == 0) {
            m = ADDR_FULL.matcher(text);
            if (m.find()) {
                hit = m.group(1);
            }
        }
        if (hit.length() == 0) {
            m = ADDR_CITY.matcher(text);
            if (m.find()) {
                hit = m.group(1);
            }
        }
        if (hit.length() == 0) {
            return "";
        }
        hit = ADDR_TAIL.matcher(hit).replaceAll("").trim();
        hit = clean(hit);
        if (hit.length() > 40) {
            hit = hit.substring(0, 40);
        }
        return hit;
    }
}
