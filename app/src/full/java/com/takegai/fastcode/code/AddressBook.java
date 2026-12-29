package com.takegai.fastcode.code;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * 预设取件点（菜鸟驿站 / 妈妈驿站 / 丰巢柜…），带一个自己认得的短标签。
 *
 * <p>解决的是「码认出来了，但这一条是送到哪个站的」：驿站短信里的站点名常常只写
 * 小区名 + 品牌，几条码一起躺在列表里全靠脑记。用户先把常去的驿站存成一两条
 * （家楼下的、公司楼下的），之后每次识别拿站点名去和预设比一遍，像就贴标签，
 * 不像就原样显示。</p>
 *
 * <p>只存本机 {@code files/addresses.json}，不联网、不上传、不参与备份。</p>
 */
public final class AddressBook {

    private static final String FILE_NAME = "addresses.json";
    /** 最多存几条：预设是「我自己常收的几个地方」，不是通讯录，超过 8 条基本是乱存 */
    public static final int MAX_ITEMS = 8;
    /** 相似度到这个分才贴标签；低了宁可不标，标错比不标更烦人 */
    public static final int MATCH_MIN = 60;

    private AddressBook() {
    }

    /** 一条预设地址 */
    public static final class Preset {
        /** 稳定 id，改地址时用它定位；码记录里不存 id，只存展示用的标签 */
        public final String id;
        /** 短标签：家 / 公司 / 学校 / 爸妈家… */
        public String label;
        /** 取件点的完整位置，比如「梧桐里小区北门菜鸟驿站」 */
        public String address;

        Preset(String id, String label, String address) {
            this.id = id;
            this.label = label == null ? "" : label;
            this.address = address == null ? "" : address;
        }
    }

    /** 匹配结果 */
    public static final class Match {
        public final Preset preset;
        public final int score;

        Match(Preset preset, int score) {
            this.preset = preset;
            this.score = score;
        }
    }

    // ------------------------------------------------------------------ 读写

    /**
     * 内存里那份预设。设置页换肤、进入预设页、每条短信做匹配都会读一次全量，
     * 按「路径 + 修改时间 + 长度」做戳，没变就不碰文件。
     */
    private static List<Preset> cache;
    private static String cachePath;
    private static long cacheStamp = Long.MIN_VALUE;

    private static long stampOf(File f) {
        return f.exists() ? (f.lastModified() * 31L + f.length()) : -1L;
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** 全部预设，按用户保存的顺序 */
    public static List<Preset> all(Context context) {
        File f = file(context);
        long stamp = stampOf(f);
        if (cache != null && stamp == cacheStamp && f.getPath().equals(cachePath)) {
            return new ArrayList<Preset>(cache);
        }
        List<Preset> list = new ArrayList<Preset>();
        if (!f.exists()) {
            cache = list;
            cachePath = f.getPath();
            cacheStamp = stamp;
            return new ArrayList<Preset>(list);
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            InputStreamReader reader = new InputStreamReader(in, "UTF-8");
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
            JSONArray array = new JSONArray(sb.toString());
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String address = o.optString("address", "");
                if (address.length() == 0) {
                    continue;
                }
                String label = o.optString("label", "");
                if (label.length() == 0) {
                    label = "地址";
                }
                list.add(new Preset(o.optString("id", "p" + i), label, address));
            }
        } catch (Exception ignored) {
            // 文件坏了就当没预设，不影响取件码本身；同样先留一份原始副本
            CodeStore.preserveCorrupt(f);
        } finally {
            close(in);
        }
        cache = list;
        cachePath = f.getPath();
        cacheStamp = stamp;
        return new ArrayList<Preset>(list);
    }

    public static int count(Context context) {
        return all(context).size();
    }

    /**
     * 加一条。地址重复（归一化后相同）时只把标签改掉，不新增第二条。
     *
     * @return 加/改后的这条；地址为空时返回 null
     */
    public static Preset add(Context context, String label, String address) {
        String addr = address == null ? "" : address.trim();
        if (addr.length() < 4) {
            return null;
        }
        String lab = label == null ? "" : label.trim();
        if (lab.length() == 0) {
            lab = "地址";
        }
        String key = normalize(addr);
        List<Preset> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (normalize(list.get(i).address).equals(key)) {
                list.get(i).label = lab;
                save(context, list);
                return list.get(i);
            }
        }
        Preset preset = new Preset(newId(), lab, addr);
        list.add(preset);
        while (list.size() > MAX_ITEMS) {
            list.remove(0);
        }
        save(context, list);
        return preset;
    }

    /** 改一条：id 找不到就当没改 */
    public static void update(Context context, String id, String label, String address) {
        if (id == null || id.length() == 0 || address == null || address.trim().length() < 4) {
            return;
        }
        List<Preset> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (id.equals(list.get(i).id)) {
                String lab = label == null ? "" : label.trim();
                list.get(i).label = lab.length() == 0 ? "地址" : lab;
                list.get(i).address = address.trim();
                save(context, list);
                return;
            }
        }
    }

    public static void remove(Context context, String id) {
        if (id == null || id.length() == 0) {
            return;
        }
        List<Preset> list = all(context);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (id.equals(list.get(i).id)) {
                list.remove(i);
            }
        }
        save(context, list);
    }

    /**
     * 用一整套新预设替换本地数据（备份恢复用）。
     *
     * <p>最多保留 {@link #MAX_ITEMS} 条；地址为空 / 完全重复的记录直接丢掉，
     * 避免恢复一份手工改过的 JSON 把地址页撑坏。</p>
     *
     * @return true 表示真的落盘了
     */
    public static boolean replaceAll(Context context, List<Preset> list) {
        List<Preset> copy = new ArrayList<Preset>();
        java.util.HashSet<String> keys = new java.util.HashSet<String>();
        if (list != null) {
            for (Preset p : list) {
                if (p == null || p.address == null || p.address.trim().length() < 4) {
                    continue;
                }
                String key = normalize(p.address);
                if (!keys.add(key)) {
                    continue;
                }
                String label = p.label == null || p.label.trim().length() == 0
                        ? "地址" : p.label.trim();
                copy.add(new Preset(p.id == null || p.id.length() == 0 ? newId() : p.id,
                        label, p.address.trim()));
                if (copy.size() >= MAX_ITEMS) {
                    break;
                }
            }
        }
        return save(context, copy);
    }

    /**
     * 落盘：临时文件 + rename，避免写到一半被系统杀掉后 addresses.json 变成半截 JSON。
     *
     * @return true 表示真的写到磁盘了
     */
    private static boolean save(Context context, List<Preset> list) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < list.size(); i++) {
            Preset p = list.get(i);
            JSONObject o = new JSONObject();
            try {
                o.put("id", p.id);
                o.put("label", p.label);
                o.put("address", p.address);
            } catch (Exception ignored) {
                continue;
            }
            array.put(o);
        }
        FileOutputStream out = null;
        File target = file(context);
        File temp = new File(target.getPath() + ".tmp");
        boolean written = false;
        try {
            out = new FileOutputStream(temp);
            OutputStreamWriter writer = new OutputStreamWriter(out, "UTF-8");
            writer.write(array.toString());
            writer.flush();
            out.getFD().sync();
            written = true;
        } catch (IOException e) {
            android.util.Log.w("FastCode", "save address book failed", e);
        } finally {
            close(out);
        }
        if (written) {
            written = CodeStore.renameOver(temp, target);
        } else {
            temp.delete();
        }
        if (written) {
            cache = new ArrayList<Preset>(list);
            cachePath = target.getPath();
            cacheStamp = stampOf(target);
        } else {
            // 写失败不让缓存假装成功，作废旧戳强制下次从文件重读
            cacheStamp = Long.MIN_VALUE;
        }
        return written;
    }

    private static String newId() {
        // 时间戳低 28 位约三天一轮回，同一毫秒加两条不同地址会撞 id；
        // 撞了之后按 id 改/删会同时命中两条。加一个自增序号兜底保证唯一。
        return "p" + Long.toHexString(System.currentTimeMillis() & 0xFFFFFFFL)
                + Long.toHexString(sIdSeq.incrementAndGet() & 0xFFFFL);
    }

    private static final java.util.concurrent.atomic.AtomicInteger sIdSeq =
            new java.util.concurrent.atomic.AtomicInteger(0);

    /** 品牌名：只写这些等于没说在哪儿 */
    private static final String[] BRANDS = {
            "菜鸟", "妈妈", "兔喜", "中通", "圆通", "申通", "韵达", "顺丰", "京东", "邮政",
            "极兔", "快宝", "小兵", "驿收发", "多多", "丰巢", "速递易", "近邻宝", "云柜", "熊猫"
    };

    /** 站点后缀：去掉之后只剩品牌，就说明没写具体位置 */
    private static final String[] STATION_TAILS = {
            "快递柜", "丰巢柜", "智能柜", "自提柜", "快递站", "服务站", "服务点", "代收点",
            "驿站", "柜", "店"
    };

    /**
     * 这条预设是不是只写了品牌，没写具体在哪儿。
     *
     * <p>「菜鸟驿站」四个字几乎出现在每条菜鸟短信里，拿它去比会给所有件贴同一个标签，
     * 比不贴更糟。这种预设照旧留着（用户可能只想记个名字），但不参与匹配，
     * 列表里提示补上小区名。</p>
     */
    public static boolean isVague(String address) {
        String n = normalize(address);
        if (n.length() == 0) {
            return true;
        }
        for (int i = 0; i < STATION_TAILS.length; i++) {
            String tail = STATION_TAILS[i];
            if (n.length() > tail.length() && n.endsWith(tail)) {
                n = n.substring(0, n.length() - tail.length());
                break;
            }
        }
        for (int i = 0; i < BRANDS.length; i++) {
            if (n.equals(BRANDS[i]) || n.equals(BRANDS[i] + "快递")) {
                return true;
            }
        }
        return n.length() < 2;
    }

    private static void close(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 匹配

    /**
     * 给一条已经认出来的地址和它所在的原文找预设。
     *
     * <p>先比地址本身（准），再比原文（能把「短信里只有小区名」的情况捞回来）。
     * 两边都不到阈值就当没匹配上，绝不硬贴一个标签。</p>
     *
     * @param address 从文字里认出来的地址，可以为空
     * @param text    这段文字（整条短信 / 整屏 / 一个气泡），可以为空
     * @return 最佳匹配；没有够像的返回 null
     */
    public static Match resolve(Context context, String address, String text) {
        List<Preset> presets = all(context);
        if (presets.isEmpty()) {
            return null;
        }
        Match direct = address == null || address.trim().length() == 0
                ? null : best(presets, normalize(address), false);
        // 地址直匹配足够像就不用再看原文了：原文里可能同时出现好几个地址
        if (direct != null && direct.score >= 75) {
            return direct;
        }
        Match loose = text == null || text.length() == 0
                ? null : best(presets, normalize(text), true);
        if (direct == null) {
            return loose != null && loose.score >= MATCH_MIN ? loose : null;
        }
        if (loose != null && loose.score > direct.score) {
            return loose.score >= MATCH_MIN ? loose : null;
        }
        return direct.score >= MATCH_MIN ? direct : null;
    }

    /** 只比一段地址（界面预览用） */
    public static Match matchAddress(Context context, String address) {
        List<Preset> presets = all(context);
        if (presets.isEmpty()) {
            return null;
        }
        Match m = best(presets, normalize(address), false);
        return m != null && m.score >= MATCH_MIN ? m : null;
    }

    private static Match best(List<Preset> presets, String raw, boolean textMode) {
        if (raw.length() == 0) {
            return null;
        }
        // 整屏/整条短信可能几千字，截一段就够判断了，别让最长公共子串退化成卡顿
        String sample = raw.length() > 4000 ? raw.substring(0, 4000) : raw;
        Match best = null;
        for (int i = 0; i < presets.size(); i++) {
            Preset p = presets.get(i);
            String key = normalize(p.address);
            if (key.length() < 4 || isVague(p.address)) {
                continue;
            }
            int score = textMode ? scoreText(sample, key) : scoreAddress(sample, key);
            if (score > 0 && (best == null || score > best.score)) {
                best = new Match(p, score);
            }
        }
        return best;
    }

    /**
     * 两个地址之间的相似度（0-100）。
     *
     * <p>顺序讲究：「完全一样 → 互相包含 → 最长公共子串占比」。包含这一级最有用：
     * 短信里常写「青禾区梧桐里小区3号楼」，预设是「云溪市青禾区梧桐里小区
     * 3号楼2单元1203」，短的那截被长的整段包住，几乎可以肯定是同一个地方。</p>
     */
    private static int scoreAddress(String a, String b) {
        if (a.length() == 0 || b.length() == 0) {
            return 0;
        }
        if (a.equals(b)) {
            return 100;
        }
        int min = Math.min(a.length(), b.length());
        int max = Math.max(a.length(), b.length());
        if (a.contains(b) || b.contains(a)) {
            // 被包住的那截越长越可信：只包住「3号楼」不算，包住「XX小区5号楼」才算
            return 88 + Math.round(12f * min / max);
        }
        int common = longestCommon(a, b);
        if (common < 4) {
            return 0;
        }
        return Math.round(100f * common / min);
    }

    /**
     * 一段长文字和一条预设地址的相似度（0-100）。
     *
     * <p>不能直接比整段：短信里还有快递公司、取件码、电话，公共子串占比会被稀释。
     * 这里先看「小区名 + 楼栋」那一截（地址里最后一个区/县/镇之后的部分）有没有
     * 原样出现在文字里，再退回最长公共子串，取高的那个。</p>
     */
    private static int scoreText(String text, String preset) {
        int score = 0;
        String core = coreOf(preset);
        if (core.length() >= 4) {
            int max = Math.min(8, core.length());
            for (int k = max; k >= 4; k--) {
                if (text.contains(core.substring(0, k))) {
                    // 4 个字 75 分，8 个字 95 分：越长越不可能是巧合
                    score = 55 + k * 5;
                    break;
                }
            }
        }
        int common = longestCommon(preset, text);
        if (common >= 5) {
            int ratio = Math.round(90f * common / preset.length());
            if (ratio > score) {
                score = ratio;
            }
        }
        return score;
    }

    /**
     * 地址里最有辨识度的那一段：最后一个「区 / 县 / 市 / 镇 / 街道」之后的文字。
     *
     * <p>「云溪市青禾区梧桐里小区3号楼2单元1203」→「梧桐里小区3号楼2单元1203」，
     * 省市区在短信里经常被省掉，真正能对上的是小区名。</p>
     */
    private static String coreOf(String address) {
        // 区/县/镇/街道/乡：取最靠后的一个，这几级之后就是小区和门牌
        int cut = -1;
        String[] districts = {"区", "县", "镇", "街道", "乡"};
        for (int i = 0; i < districts.length; i++) {
            int idx = address.lastIndexOf(districts[i]);
            // 「小区」里的「区」不算行政区分界，后面至少还得剩两个字
            if (idx >= 0 && idx + 2 < address.length() && idx > cut) {
                cut = idx;
            }
        }
        if (cut < 0) {
            // 没有区县时才退回「市」，而且取第一个：「郑州市城市花园」里的第二个
            // 「市」是小区名的一部分，按最后一个切会把「城」字切掉
            cut = address.indexOf("市");
        }
        if (cut < 0) {
            return address;
        }
        String core = address.substring(cut + 1);
        return core.length() >= 4 ? core : address;
    }

    /**
     * 最长公共子串长度（不是子序列）。
     *
     * <p>用一维滚动数组，内存 O(min)；短的那个当列，长的当行。地址几时个字、
     * 文字最多 4000 字，最坏一百万次比较，手机上也就几毫秒。</p>
     */
    private static int longestCommon(String a, String b) {
        if (a.length() == 0 || b.length() == 0) {
            return 0;
        }
        String cols = a.length() <= b.length() ? a : b;
        String rows = a.length() <= b.length() ? b : a;
        int n = cols.length();
        int[] dp = new int[n + 1];
        int best = 0;
        for (int i = 1; i <= rows.length(); i++) {
            char rc = rows.charAt(i - 1);
            int prev = 0;   // 上一行左上角的值，滚动时先存起来
            for (int j = 1; j <= n; j++) {
                int up = dp[j];
                if (rc == cols.charAt(j - 1)) {
                    dp[j] = prev + 1;
                    if (dp[j] > best) {
                        best = dp[j];
                    }
                } else {
                    dp[j] = 0;
                }
                prev = up;
            }
        }
        return best;
    }

    /**
     * 归一化：全角转半角、去空白标点、大小写不敏感、「號/号」统一。
     *
     * <p>只留汉字、字母、数字。地址里那些「-」「#」「（」在短信和手输之间永远
     * 对不齐，留着只会让本来一样的两个地址比不上。</p>
     */
    public static String normalize(String raw) {
        if (raw == null || raw.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '\uFF01' && c <= '\uFF5E') {
                c = (char) (c - 0xFEE0);
            } else if (c == '\u3000') {
                c = ' ';
            }
            if (c == '號') {
                c = '号';
            }
            if (c >= '\u4e00' && c <= '\u9fa5') {
                sb.append(c);
            } else if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c >= 'a' && c <= 'z') {
                sb.append(c);
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) (c + 32));
            }
        }
        return sb.toString();
    }
}
