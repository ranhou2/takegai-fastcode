package com.takegai.fastcode.screen;

import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;

import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.code.CodeExtractor;
import com.takegai.fastcode.code.CodeSaver;
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.PickupCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 读屏取码的本机状态与落库逻辑。
 *
 * <p>和 2.4.0 那版最大的不同：<b>没有任何时间窗</b>。开关一直是开的，
 * 什么时候读由用户点一下悬浮按钮决定，点几次读几次，不想读了手动关掉。</p>
 */
public final class ScreenHarvest {

    /** 存下来的码统一记这个来源，列表里能看出是读屏来的 */
    public static final String SOURCE = "读屏";

    private ScreenHarvest() {
        // 工具类，不允许实例化
    }

    /** 读屏开关（真正的闸门是系统「无障碍」里的授权，这里只是用户意向） */
    public static boolean isOn(Context context) {
        return ThemeManager.isScreenOn(context);
    }

    public static void setOn(Context context, boolean on) {
        ThemeManager.setScreenOn(context, on);
    }

    /**
     * 「现在这条路到底通不通」——三条路合成一个答案。
     *
     * <p>悬浮按钮、首页那行按钮、「按钮该不该出现」都只关心这一个问题，
     * 以前各写一遍，结果 Shizuku 模式下按钮还是按无障碍授权来判断，
     * 明明能用却一直是灰的。收在这里，以后再加第四条路也只改这里。</p>
     */
    public static boolean isCaptureReady(Context context) {
        return CaptureMode.usable(context, ThemeManager.getScreenMode(context));
    }


    /**
     * 本应用的无障碍服务是不是已经被系统启用。
     *
     * <p>覆盖安装 APK 一定会把这条授权清掉，而开关本身还留在偏好里，
     * 所以界面上的「已开启」必须两个条件同时成立，否则会骗人。</p>
     */
    public static boolean isServiceOn(Context context) {
        String enabled = readEnabledServices(context);
        if (enabled == null || enabled.length() == 0) {
            return false;
        }
        ComponentName component = new ComponentName(context, HarvestService.class);
        String flat = component.flattenToString();
        String shortForm = component.flattenToShortString();
        String[] parts = enabled.split(":");
        for (int i = 0; i < parts.length; i++) {
            String item = parts[i].trim();
            if (item.equals(flat) || item.equals(shortForm)) {
                return true;
            }
        }
        // 有的 ROM 存的是「包名/类名全写」，flattenToString 与它对不上时再兜一层
        for (int i = 0; i < parts.length; i++) {
            String item = parts[i].trim();
            if (item.startsWith(context.getPackageName() + "/")
                    && item.indexOf(HarvestService.class.getSimpleName()) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static String readEnabledServices(Context context) {
        try {
            return Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (Throwable ignored) {
            // 极少数 ROM 会在这里抛 SecurityException，按「没开」处理
            return null;
        }
    }

    /** 一次读取的结果：这一屏认出几个码、其中几个是新存下的、几个是已取过被跳过的 */
    public static final class Result {
        /** 这一屏里认出来的取件码（可能之前就存过） */
        public final List<String> found;
        /** 真正新加进列表的码 */
        public final List<String> added;
        /** 认出但已经点过「已取」的码：按设计不再重复记 */
        public int skippedTaken;
        /** 这一屏的码里有没有缺快递公司 / 驿站 / 地址的（文字层常见，要靠截图 OCR 补） */
        public boolean missingMeta;

        Result(List<String> found, List<String> added) {
            this.found = found;
            this.added = added;
        }
    }

    /**
     * 直接存一个已经认准的码（OCR 精读那条路用）。
     *
     * <p>不能拿 {@link #save} 传：那个会把字符串当成「一整屏文字」再抽一次码，
     * 而精读出来的就只是「583716」六个字，旁边没有任何标签，抽码会一个字都抽不出来。</p>
     *
     * @param hint 用来抽快递公司/驿站的上下文（可以是整屏文字，也可以为空）
     */
    public static Result saveCode(Context context, String code, String hint) {
        List<String> found = new ArrayList<String>();
        List<String> added = new ArrayList<String>();
        if (code == null || code.length() == 0) {
            return new Result(found, added);
        }
        String text = hint == null ? "" : hint;
        found.add(code);
        // 先和最近短信里的原文对：短信是文本，不会把 3 读成 5；
        // 对不上再和库里已有的码对。库里现在存的是这条 84-1-9252 的正确读法，
        // 下次 OCR 再把它读成 84-1-7252 时按已有的记，不会多出一行假码。
        String saveHint = text;
        SmsHints.Match match = SmsHints.match(context, code);
        String saveCode = match != null ? match.code : canonicalScreenCode(context, code);
        if (match != null) {
            saveHint = match.body;
        }
        // 和 saveCodes 一样按码就近取上下文：一张待取页上「1-2-7013 中通」
        // 「6-1-3463 申通」各在各的卡片里，整屏共用一个公司会全贴错。
        Result result = new Result(found, added);
        CodeSaver.Saved saved = CodeSaver.save(context, saveCode, saveHint,
                scopeOf(saveHint, saveCode), SOURCE, false);
        if (saved.isNew()) {
            added.add(saveCode);
        } else if (saved.isTaken()) {
            result.skippedTaken++;
        }
        return result;
    }

    /**
     * 把这一屏的文字交给抽码逻辑，命中的存下来。
     *
     * <p>同一屏反复点不会重复记录：{@link CodeStore#add} 遇到待取的码只刷新时间，
     * 遇到已经取过的直接跳过（{@link CodeStore#ADD_TAKEN}），不会把取完的件重新顶上来。</p>
     */
    public static Result save(Context context, String text) {
        List<String> found = new ArrayList<String>();
        List<String> added = new ArrayList<String>();
        if (text == null || text.length() == 0) {
            return new Result(found, added);
        }
        return saveCodes(context, CodeExtractor.extractScreenAll(text), text, SOURCE);
    }

    /**
     * 存一组「已经抽好的码」。
     *
     * <p>给自动抓码用：那边读的是短信 / 通知原文，用 {@code extractAll}（粘贴级）抽码，
     * 和读屏用的 {@code extractScreenAll} 不是同一套规则。若还走 {@link #save} 会二次抽取、
     * 两边结果可能不一致，所以让调用方把抽好的码直接交过来。</p>
     *
     * @param source 列表里显示的来源（「短信」「通知」这类），区别于读屏
     */
    public static Result saveCodes(Context context, List<String> codes, String text, String source) {
        return saveCodes(context, codes, text, source, true);
    }

    /**
     * @param touchExisting 见 {@link CodeStore#addEx}：回补历史短信传 false，
     *                      已经在列表里的码只补信息，不改时间也不置顶
     */
    public static Result saveCodes(Context context, List<String> codes, String text,
                                   String source, boolean touchExisting) {
        List<String> found = new ArrayList<String>();
        List<String> added = new ArrayList<String>();
        Result result = new Result(found, added);
        if (codes == null || codes.isEmpty()) {
            return result;
        }
        String hint = text == null ? "" : text;
        String src = source == null || source.length() == 0 ? SOURCE : source;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        java.util.List<String> savedCodes = new java.util.ArrayList<String>();
        for (int i = 0; i < codes.size(); i++) {
            String code = codes.get(i);
            if (code == null || code.length() == 0 || !seen.add(code)) {
                continue;
            }
            found.add(code);
            // 一张「待取件」页常有几个码，快递公司各在各的卡片里：
            // 「1-2-7013 中通」「6-1-3463 申通」「8-1-1615 韵达」。
            // 以前整屏只抽一次公司/地点，再贴给所有码，四条全变成「中通」。
            // 现在每个码只用它上下几行当上下文；窗口里没有的（比如分组标题上的
            // 店名离得远）再退回整屏补。
            String saveCode = code;
            String saveHint = hint;
            if (SOURCE.equals(src)) {
                SmsHints.Match match = SmsHints.match(context, code);
                if (match != null) {
                    saveCode = match.code;
                    saveHint = match.body;
                } else {
                    saveCode = canonicalScreenCode(context, code);
                }
            }
            CodeSaver.Saved saved = CodeSaver.save(context, saveCode, saveHint,
                    scopeOf(saveHint, saveCode), src, false, touchExisting);
            savedCodes.add(saveCode);
            if (saved.isNew()) {
                added.add(saveCode);
            } else if (saved.isTaken()) {
                result.skippedTaken++;
            }
        }
        result.missingMeta = needsMeta(context, savedCodes);
        return result;
    }

    /**
     * 这些码里有没有缺驿站 / 地址 / 快递公司的。
     *
     * <p>文字层只能拿到控件上的字，短信卡片里的地址表格、WebView 里的图片地址都拿不到；
     * 这时候需要再截一张图交给 OCR 补。查不到记录的也按「缺」处理，让调用方补一次。</p>
     */
    public static boolean needsMeta(Context context, List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return false;
        }
        java.util.Set<String> want = new java.util.HashSet<String>();
        for (int i = 0; i < codes.size(); i++) {
            String code = codes.get(i);
            if (code != null && code.length() > 0) {
                want.add(code);
            }
        }
        if (want.isEmpty()) {
            return false;
        }
        List<PickupCode> all = CodeStore.all(context);
        for (int i = 0; i < all.size(); i++) {
            PickupCode item = all.get(i);
            if (!want.remove(item.code)) {
                continue;
            }
            if (item.courier.length() == 0 && item.place.length() == 0
                    && item.address.length() == 0 && item.addrLabel.length() == 0) {
                return true;
            }
        }
        return !want.isEmpty();
    }

    /**
     * 只补信息：给已经存过的码补快递公司 / 驿站 / 地址，不动时间、不动「已取」。
     *
     * <p>读屏先命中文字层只拿到码，地址在截图里时走这条。</p>
     */
    public static void fillMeta(Context context, String code, String text) {
        if (code == null || code.length() == 0) {
            return;
        }
        String all = text == null ? "" : text;
        SmsHints.Match match = SmsHints.match(context, code);
        String target = match != null ? match.code : canonicalScreenCode(context, code);
        // OCR 的整屏文字优先：短信 body 有时只有正文，卡片表格里的「取件地址」不在里面
        String hint = all;
        if (match != null) {
            hint = all.length() == 0 ? match.body : all + "\n" + match.body;
        }
        CodeSaver.fillMeta(context, target, hint, scopeOf(hint, target));
    }

    /**
     * 取这个码上下各 2 行当上下文。
     *
     * <p>OCR 出来的文字是一行一个节点，没有空行分段，所以不能像粘贴识别那样按空行
     * 切块。码下面通常紧跟「中通 7904…」「申通 7754…」，上面是到站时间和本人尾号；
     * 往下多给两行是为了把公司名收进来，又不至于把隔壁卡片的公司也捞进来。
     * 之前给 3 行，上一张卡的「韵达快递」正好落在窗口里，就把申通的件贴成韵达。</p>
     */
    private static String scopeOf(String text, String code) {
        if (text.length() == 0) {
            return text;
        }
        String needle = code.replace("-", "");
        String[] lines = text.split("\n");
        int hit = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].replace("-", "").contains(needle)
                    || lines[i].replaceAll("[^0-9A-Za-z]", "").contains(needle)) {
                hit = i;
                break;
            }
        }
        if (hit < 0) {
            return text;
        }
        // 遇到「另一条码」就停，卡片边界天然就在这里；窗口也收窄到 2 行，
        // 不让上一张卡的公司名跨进来。
        int from = hit;
        for (int i = hit - 1; i >= Math.max(0, hit - 2); i--) {
            if (lineHasOtherCode(lines[i], needle)) {
                break;
            }
            from = i;
        }
        int to = hit;
        for (int i = hit + 1; i <= Math.min(lines.length - 1, hit + 2); i++) {
            if (lineHasOtherCode(lines[i], needle)) {
                break;
            }
            to = i;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /** 这一行是不是「别的码」：码形 3~8 位数字 / 带横杠短码，且与当前码不同 */
    private static boolean lineHasOtherCode(String line, String needle) {
        // 「手机尾号0445的包裹」里的 0445 是手机号后四位，不是另一条取件码。
        // 不排掉的话，码下面这条尾号会把窗口卡死在码本身，
        // 下一行的「韵达快递」就进不来，034298 这种纯数字码就认不出公司。
        if (line.contains("尾号") || line.contains("尾 号")
                || line.contains("手机号") || line.contains("电话")) {
            return false;
        }
        String flat = line.replace("-", "");
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("[0-9A-Za-z]{3,10}").matcher(flat);
        while (m.find()) {
            String token = m.group();
            if (token.equalsIgnoreCase(needle)) {
                continue;
            }
            if (token.matches("[0-9]{3,8}")
                    || token.matches("[0-9A-Za-z]{1,4}[0-9]{3,6}")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 屏幕 OCR 读出来的码，和库里已有的码对一下只差一位的读法。
     *
     * <p>前提是库里那条是读对的（84-1-9252）。之后 OCR 再把它读成
     * 84-1-7252、12-5-9863 时按已有的记，不再多出一行取不了的假码。
     * 只比较三段式、第一段相同、去掉横杠后只差一个字符的；普通 6 位数字码不参与。</p>
     */
    private static String canonicalScreenCode(Context context, String code) {
        if (context == null || code == null || code.indexOf('-') < 0) {
            return code;
        }
        java.util.List<com.takegai.fastcode.code.PickupCode> all =
                com.takegai.fastcode.code.CodeStore.all(context);
        String norm = normalizeCode(code);
        String head = firstSegment(code);
        for (int i = 0; i < all.size(); i++) {
            com.takegai.fastcode.code.PickupCode p = all.get(i);
            if (p == null || p.code == null || p.code.length() == 0) {
                continue;
            }
            if (p.code.equalsIgnoreCase(code)) {
                return p.code;
            }
            if (p.code.indexOf('-') < 0 || !firstSegment(p.code).equalsIgnoreCase(head)) {
                continue;
            }
            String other = normalizeCode(p.code);
            if (Math.abs(norm.length() - other.length()) <= 1 && oneEditApart(norm, other)) {
                android.util.Log.i("FastCodeScreen",
                        "screen variant " + code + " -> existing " + p.code);
                return p.code;
            }
        }
        return code;
    }

    private static String normalizeCode(String code) {
        return code.replace("-", "").replace(" ", "")
                .toLowerCase(java.util.Locale.ROOT);
    }

    private static String firstSegment(String code) {
        int i = code.indexOf('-');
        return i < 0 ? code : code.substring(0, i);
    }

    /** 两个字符串是否只差一次增/删/改 */
    private static boolean oneEditApart(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > 1) {
            return false;
        }
        if (la == lb) {
            int diff = 0;
            for (int i = 0; i < la; i++) {
                if (a.charAt(i) != b.charAt(i) && ++diff > 1) {
                    return false;
                }
            }
            return true;
        }
        String longer = la > lb ? a : b;
        String shorter = la > lb ? b : a;
        int i = 0;
        int j = 0;
        int skipped = 0;
        while (i < longer.length() && j < shorter.length()) {
            if (longer.charAt(i) == shorter.charAt(j)) {
                i++;
                j++;
            } else {
                if (++skipped > 1) {
                    return false;
                }
                i++;
            }
        }
        return skipped + (longer.length() - i) <= 1;
    }
}
