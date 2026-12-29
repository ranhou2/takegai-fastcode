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
 * 取件码记录的本地存储。
 *
 * <p>就是一个 JSON 文件（{@code files/codes.json}），不进数据库、不联网、不上传。
 * 数据量本来就小（几十条），每次读全量、写全量，代码短且不会出错。</p>
 */
public final class CodeStore {

    private static final String FILE_NAME = "codes.json";
    /** 最多留这么多条，超出的按时间从旧到新丢 */
    private static final int MAX_ITEMS = 200;

    /** 新存下一条 */
    public static final int ADD_NEW = 1;
    /** 之前就有，只补了信息 / 刷新了时间 */
    public static final int ADD_EXISTS = 0;
    /** 之前就有而且已经取过了：这次一律不动它 */
    public static final int ADD_TAKEN = -1;

    private CodeStore() {
    }

    /**
     * 内存里的那一份。
     *
     * <p>首页每次 onResume、每次识别出新码、每次标记已取都会读一遍全量列表，
     * 以前是「开文件 + 逐字符读 + JSON 解析」走一遍——几十条记录也要一两毫秒，
     * 而这几毫秒经常正好压在翻页/返回的动画帧上。文件只有本应用会写，
     * 所以按「路径 + 修改时间 + 长度」做戳，没变就直接给内存里这份。</p>
     */
    private static List<PickupCode> cache;
    private static String cachePath;
    private static long cacheStamp = Long.MIN_VALUE;

    /** 文件戳：修改时间 + 长度，任何一个变了都算变 */
    private static long stampOf(File f) {
        return f.exists() ? (f.lastModified() * 31L + f.length()) : -1L;
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** 全部记录，新的在前 */
    public static List<PickupCode> all(Context context) {
        File f = file(context);
        long stamp = stampOf(f);
        if (cache != null && stamp == cacheStamp && f.getPath().equals(cachePath)) {
            // 返回副本：调用方会往里加、删、排序，攒完再 save
            return new ArrayList<PickupCode>(cache);
        }
        List<PickupCode> list = new ArrayList<PickupCode>();
        if (!f.exists()) {
            cache = list;
            cachePath = f.getPath();
            cacheStamp = stamp;
            return new ArrayList<PickupCode>(list);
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
                String code = o.optString("code", "");
                if (code.length() == 0) {
                    continue;
                }
                list.add(new PickupCode(code, o.optLong("time", 0L),
                        o.optBoolean("taken", false), o.optString("source", ""),
                        o.optString("courier", ""), o.optString("place", ""),
                        o.optString("tracking", ""), o.optString("address", ""),
                        o.optString("addrLabel", ""), o.optString("goods", "")));
            }
        } catch (Exception ignored) {
            // 文件坏了就当空列表，不让首页因为一条脏数据起不来；
            // 但先把原始内容原样留一份，绝不让下一次 save 把它彻底覆盖掉
            preserveCorrupt(f);
        } finally {
            close(in);
        }
        cache = list;
        cachePath = f.getPath();
        cacheStamp = stamp;
        return new ArrayList<PickupCode>(list);
    }

    /**
     * 把解析失败的原始文件复制成 {@code codes.json.bad-<时间戳>}。
     *
     * <p>只在文件真的存在且非空时做；失败也不抛异常。保留副本而不是改名，
     * 是为了不影响当前读取流程，同时用户的数据仍然在磁盘上，可以手工找回。</p>
     */
    static void preserveCorrupt(File file) {
        if (file == null || !file.exists() || file.length() == 0) {
            return;
        }
        File copy = new File(file.getPath() + ".bad-" + System.currentTimeMillis());
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(file);
            out = new FileOutputStream(copy);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.getFD().sync();
            android.util.Log.w("FastCode", "corrupt store preserved: " + copy.getName());
        } catch (Exception e) {
            android.util.Log.w("FastCode", "preserve corrupt store failed", e);
        } finally {
            close(in);
            close(out);
        }
    }

    /**
     * 加一条。同一个码已存在时只刷新时间并把它挪到最前面，不重复记。
     *
     * @return true 表示是新码，false 表示之前就有
     */
    public static boolean add(Context context, String code, String source) {
        return add(context, code, source, "", "");
    }

    /**
     * 加一条，并顺手记下认出来的快递公司和取件点（认不出就传空串）。
     *
     * @return true 表示是新码，false 表示之前就有
     */
    public static boolean add(Context context, String code, String source, String courier, String place) {
        return add(context, code, source, courier, place, "", "");
    }

    /**
     * 加一条，并把认出来的快递公司、取件点、单号、地址一起记下（认不出就传空串）。
     *
     * @return true 表示是新码，false 表示之前就有（含「已经取过、这次跳过」）
     */
    public static boolean add(Context context, String code, String source, String courier,
                              String place, String tracking, String address) {
        return addEx(context, code, source, courier, place, tracking, address, "", false)
                == ADD_NEW;
    }

    public static int addEx(Context context, String code, String source, String courier,
                            String place, String tracking, String address, String addrLabel,
                            boolean reviveTaken) {
        return addEx(context, code, source, courier, place, tracking, address, addrLabel,
                reviveTaken, true);
    }

    /**
     * 加一条，并说明到底发生了什么。
     *
     * <p><b>已经点过「已取」的码不再复活</b>：短信回补、读屏、截图识别都会反复看到
     * 同一条旧短信，以前这里会把 {@code taken} 重置成 false、刷新时间、再顶到列表
     * 最上面，用户明明取完了，一按「读取短信」它又回来了。现在遇到已取的记录直接
     * 返回 {@link #ADD_TAKEN}，时间、标签、已取状态一概不动。</p>
     *
     * <p>只有用户手动敲码（{@code reviveTaken = true}）才允许把已取的翻回来——
     * 那是明确说「我要再记一次」，不是又被扫到。</p>
     *
     * @param touchExisting 扫到「已经记过、还没取」的码时，要不要刷新时间并顶到最前。
     *        读屏和实时短信传 true——看到它说明这个件此刻还在待取；手动回补传 false，
     *        那是在补历史，不该把三天前的老码时间改成现在、把首页顺序全冲乱。
     * @return {@link #ADD_NEW} / {@link #ADD_EXISTS} / {@link #ADD_TAKEN}
     */
    public static int addEx(Context context, String code, String source, String courier,
                            String place, String tracking, String address, String addrLabel,
                            boolean reviveTaken, boolean touchExisting) {
        if (code == null || code.length() == 0) {
            return ADD_EXISTS;
        }
        List<PickupCode> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                PickupCode old = list.get(i);
                if (old.taken && !reviveTaken) {
                    // 取过的件不再识别：不刷新时间、不改信息，也不写盘
                    return ADD_TAKEN;
                }
                if (!touchExisting) {
                    // 回补历史：位置和时间都保持原样，只把缺的快递公司/驿站着补上。
                    // 补完真没变化就不写盘，免得一次回补几百条触发几百次全量落盘。
                    String c0 = old.courier;
                    String p0 = old.place;
                    String t0 = old.tracking;
                    String a0 = old.address;
                    String l0 = old.addrLabel;
                    merge(old, courier, place, tracking, address, addrLabel);
                    boolean grew = !android.text.TextUtils.equals(c0, old.courier)
                            || !android.text.TextUtils.equals(p0, old.place)
                            || !android.text.TextUtils.equals(t0, old.tracking)
                            || !android.text.TextUtils.equals(a0, old.address)
                            || !android.text.TextUtils.equals(l0, old.addrLabel);
                    if (grew) {
                        save(context, list);
                    }
                    return ADD_EXISTS;
                }
                list.remove(i);
                old.time = System.currentTimeMillis();
                old.taken = false;
                boolean wasScreen = SOURCE_SCREEN.equals(old.source);
                old.source = source == null ? old.source : source;
                // 读屏重扫时允许纠正快递公司：老版本会把隔壁卡片的公司贴过来，
                // 重扫一次就该改对，否则用户只能删记录。短信/回补路径仍然只补空值。
                merge(old, courier, place, tracking, address, addrLabel,
                        SOURCE_SCREEN.equals(source) && wasScreen);
                list.add(0, old);
                save(context, list);
                return ADD_EXISTS;
            }
        }
        list.add(0, new PickupCode(code, System.currentTimeMillis(), false, source,
                courier, place, tracking, address, addrLabel));
        while (list.size() > MAX_ITEMS) {
            list.remove(list.size() - 1);
        }
        save(context, list);
        return ADD_NEW;
    }

    /**
     * 只补快递公司 / 驿站 / 单号 / 地址，不动时间、不动「已取」状态。
     *
     * <p>和 {@link #addEx} 的区别：记录已经点过「已取」时，addEx 会直接跳过，
     * 但读屏补信息不该受这个限制——码取走了，驿站和地址仍然该补上。</p>
     *
     * @return 真的补进了新字段才返回 true
     */
    public static boolean fillMeta(Context context, String code, String courier, String place,
                                   String tracking, String address) {
        if (code == null || code.length() == 0) {
            return false;
        }
        List<PickupCode> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            PickupCode old = list.get(i);
            if (!old.code.equalsIgnoreCase(code)) {
                continue;
            }
            String c0 = old.courier;
            String p0 = old.place;
            String t0 = old.tracking;
            String a0 = old.address;
            merge(old, courier, place, tracking, address, "");
            boolean grew = !android.text.TextUtils.equals(c0, old.courier)
                    || !android.text.TextUtils.equals(p0, old.place)
                    || !android.text.TextUtils.equals(t0, old.tracking)
                    || !android.text.TextUtils.equals(a0, old.address);
            if (grew) {
                save(context, list);
            }
            return grew;
        }
        return false;
    }

    /** 这条码是不是已经取过了（没有这条记录也返回 false） */
    public static boolean isTaken(Context context, String code) {
        if (code == null || code.length() == 0) {
            return false;
        }
        for (PickupCode item : all(context)) {
            if (item.code.equalsIgnoreCase(code)) {
                return item.taken;
            }
        }
        return false;
    }

    /** 手动给一条码贴预设取件点简称；传空串表示取消 */
    public static void setAddrLabel(Context context, String code, String label) {
        if (code == null || code.length() == 0) {
            return;
        }
        List<PickupCode> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                list.get(i).addrLabel = label == null ? "" : label.trim();
                break;
            }
        }
        save(context, list);
    }

    /**
     * 给一条码写「物品」；传空串表示清掉。
     *
     * <p>物品是用户自己填的（快递 / 生鲜 / 药），不是从原文里认出来的，
     * 所以不走 {@link #merge} 的「只补空值」那一套，编辑里改什么就是什么。</p>
     */
    public static void setGoods(Context context, String code, String goods) {
        if (code == null || code.length() == 0) {
            return;
        }
        List<PickupCode> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                list.get(i).goods = goods == null ? "" : goods.trim();
                break;
            }
        }
        save(context, list);
    }

    /** 标记已取 / 撤销已取 */
    public static void setTaken(Context context, String code, boolean taken) {
        List<PickupCode> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                list.get(i).taken = taken;
                break;
            }
        }
        save(context, list);
    }

    /**
     * 改一条记录的码值。
     *
     * <p>典型场景：截图识别把「34-1-1254」认成了「54-1-1254」，码明明在眼前却不敢用，
     * 只能删掉重敲。这里允许原地改，时间、来源、已取状态都不动，只换码值。</p>
     *
     * <p>改成的新码如果列表里已经有了（比如两条记录其实是一个码），不新建、也不丢信息：
     * 把旧记录里认出来的快递公司/取件点/单号/地址并到那条已有记录上，再删掉旧的，
     * 免得列表里出现两个一样的码。</p>
     *
     * @return true 表示改成了
     */
    public static boolean update(Context context, String oldCode, String newCode) {
        return update(context, oldCode, newCode, "", "", "", "");
    }

    /**
     * 改码值，并把这次从原文里重新认出来的信息补上。
     *
     * <p>补的规则和 {@link #add} 一致：<b>只填空字段，不覆盖已有内容</b>。
     * 这样「把整条短信粘进去重新认」既能纠错码值，又能把当初没认出来的
     * 快递公司、取件点补齐，同时不会把用户看到的正确信息冲掉。</p>
     */
    public static boolean update(Context context, String oldCode, String newCode,
                                 String courier, String place, String tracking, String address) {
        return update(context, oldCode, newCode, courier, place, tracking, address, "");
    }

    /** 同上，顺带把匹配到的预设地址标签补上（只填空的） */
    public static boolean update(Context context, String oldCode, String newCode,
                                 String courier, String place, String tracking, String address,
                                 String addrLabel) {
        if (oldCode == null || oldCode.length() == 0) {
            return false;
        }
        if (newCode == null || newCode.length() == 0) {
            return false;
        }
        List<PickupCode> list = all(context);
        int from = -1;
        int to = -1;
        if (oldCode.equalsIgnoreCase(newCode)) {
            // 码没改，但可能是粘了整条短信进来补信息（码值一样、快递和驿站当初没认出来）
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).code.equalsIgnoreCase(oldCode)) {
                    PickupCode same = list.get(i);
                    merge(same, courier, place, tracking, address, addrLabel);
                    save(context, list);
                    return true;
                }
            }
            return false;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(oldCode)) {
                from = i;
            }
            if (list.get(i).code.equalsIgnoreCase(newCode)) {
                to = i;
            }
        }
        if (from < 0) {
            return false;
        }
        PickupCode source = list.get(from);
        PickupCode edited = new PickupCode(newCode, source.time, source.taken, source.source,
                source.courier, source.place, source.tracking, source.address, source.addrLabel,
                source.goods);
        if (to >= 0) {
            // 目标码已经存在：把信息并过去（只补空字段），再删掉旧的那条，
            // 免得列表里出现两个一模一样的码。
            PickupCode target = list.get(to);
            merge(target, edited);
            merge(target, courier, place, tracking, address, addrLabel);
            list.remove(from);
        } else {
            // code 是 final 的，改码值只能换一个新对象；其余字段原样带过去
            merge(edited, courier, place, tracking, address, addrLabel);
            list.set(from, edited);
        }
        save(context, list);
        return true;
    }

    /** 把一条记录里非空的字段补进另一条（只填空的） */
    private static void merge(PickupCode target, PickupCode extra) {
        merge(target, extra.courier, extra.place, extra.tracking, extra.address, extra.addrLabel);
        if (target.goods.length() == 0 && extra.goods.length() > 0) {
            target.goods = extra.goods;
        }
    }

    /** 把这几样补进记录（只填空的，不覆盖已有内容） */
    private static void merge(PickupCode target, String courier, String place,
                              String tracking, String address) {
        merge(target, courier, place, tracking, address, "");
    }

    /** 读屏来源的固定文案，和 {@code ScreenHarvest.SOURCE} 保持一致 */
    private static final String SOURCE_SCREEN = "读屏";

    /** 把这几样补进记录（只填空的，不覆盖已有内容） */
    private static void merge(PickupCode target, String courier, String place,
                              String tracking, String address, String addrLabel) {
        merge(target, courier, place, tracking, address, addrLabel, false);
    }

    /**
     * @param replaceMeta 读屏重扫时允许把已有公司名 / 站点名改成这次认出来的。
     *                    只在「新旧都是读屏」时打开，短信里的信息不被覆盖。
     */
    private static void merge(PickupCode target, String courier, String place,
                              String tracking, String address, String addrLabel,
                              boolean replaceMeta) {
        if (courier != null && courier.length() > 0) {
            // 驿站/菜鸟只是代收点，不是承运方；这次认出了真快递就把它换掉，
            // 哪怕老记录是短信补进来的（菜鸟短信开头「【菜鸟驿站】」很容易认成驿站代收）。
            boolean oldPickup = target.courier.equals("驿站代收") || target.courier.equals("菜鸟");
            boolean newPickup = courier.equals("驿站代收") || courier.equals("菜鸟");
            if (target.courier.length() == 0
                    || (replaceMeta && !courier.equals(target.courier))
                    || (oldPickup && !newPickup)) {
                target.courier = courier;
            }
        }
        if (place != null && place.length() > 0) {
            if (target.place.length() == 0) {
                target.place = place;
            } else if (replaceMeta && place.length() > target.place.length()
                    && place.contains(target.place)) {
                // 读屏重扫时允许把站点名改得更完整：老版本先看到标题上的
                // 「菜鸟驿站」，把下面的「取件地址：威职菜鸟驿站」丢掉了，
                // 重扫一次应该补成完整的「威职菜鸟驿站」；反过来（新名字更短）
                // 不覆盖，避免把用户已经看到的正确全名截短。
                target.place = place;
            }
        }
        if (target.tracking.length() == 0 && tracking != null && tracking.length() > 0) {
            target.tracking = tracking;
        }
        if (target.address.length() == 0 && address != null && address.length() > 0) {
            target.address = address;
        }
        if (target.addrLabel.length() == 0 && addrLabel != null && addrLabel.length() > 0) {
            target.addrLabel = addrLabel;
        }
    }

    public static void remove(Context context, String code) {
        List<PickupCode> list = all(context);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                list.remove(i);
            }
        }
        save(context, list);
    }

    /**
     * 一次性清掉全部「已取」记录，返回删掉的条数。
     *
     * <p>已取的码留着只是沉在列表底部占地方；真取完快递的人希望它整批消失，
     * 而不是一条条点删除。返回条数是为了给一句「删了几条」的回执。</p>
     */
    public static int removeTaken(Context context) {
        List<PickupCode> list = all(context);
        int removed = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).taken) {
                list.remove(i);
                removed++;
            }
        }
        if (removed > 0) {
            save(context, list);
        }
        return removed;
    }

    /**
     * 把刚刚清掉的一批记录放回去（「清空已取」的撤销）。
     *
     * <p>只补当前列表里没有的码：清空之后要是短信 / 读屏又存了新码，
     * 那些记录原样保留，不会被这次撤销覆盖。恢复的记录保持原来的时间和已取状态，
     * 追加在末尾——它们本来就是沉底的已取记录，位置不会跳。</p>
     *
     * @return 真正补回去的条数；写盘失败返回 0
     */
    public static int restore(Context context, List<PickupCode> items) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        List<PickupCode> list = all(context);
        java.util.HashSet<String> have = new java.util.HashSet<String>();
        for (PickupCode item : list) {
            if (item.code != null) {
                have.add(item.code.toUpperCase(java.util.Locale.ROOT));
            }
        }
        int added = 0;
        for (PickupCode item : items) {
            if (item == null || item.code == null || item.code.length() == 0) {
                continue;
            }
            if (have.add(item.code.toUpperCase(java.util.Locale.ROOT))) {
                list.add(item);
                added++;
            }
        }
        if (added == 0) {
            return 0;
        }
        while (list.size() > MAX_ITEMS) {
            list.remove(list.size() - 1);
        }
        return save(context, list) ? added : 0;
    }

    /**
     * 排序后的记录：待取的在前，已取的沉底，两段各自保持原有相对顺序。
     *
     * <p>这样点了「已取」以后它自己就掉到下面去了，不用手点排序，没取的自动顶上来。</p>
     */
    public static List<PickupCode> pendingFirst(Context context) {
        List<PickupCode> list = all(context);
        List<PickupCode> pending = new ArrayList<PickupCode>();
        List<PickupCode> taken = new ArrayList<PickupCode>();
        for (PickupCode item : list) {
            if (item.taken) {
                taken.add(item);
            } else {
                pending.add(item);
            }
        }
        pending.addAll(taken);
        return pending;
    }

    /**
     * 待取的按取件地址聚在一起：同一个驿站 / 收货地址的码相邻，已取的照旧沉底。
     *
     * <p>2.8.2：跑驿站取件时一次拿好几家，同地址的摆一起能少跑一趟。
     * 分组的 key 优先用取件点 place（认出来的驿站 / 柜机），没有就用详细 address，
     * 组内保持原来的时间顺序。</p>
     *
     * <p>没有地址的（绝大多数是「手动添加」敲进来的）以前被统一甩到列表最后，
     * 首页又只画前三条，于是手动加的码永远看不见。现在它们各自成一组、留在原本的
     * 时间位置——新加的码本来就在最前面，一眼就能看到。</p>
     */
    public static List<PickupCode> pendingGroupedByAddress(Context context) {
        List<PickupCode> list = all(context);
        List<PickupCode> pending = new ArrayList<PickupCode>();
        List<PickupCode> taken = new ArrayList<PickupCode>();
        for (PickupCode item : list) {
            if (item.taken) {
                taken.add(item);
            } else {
                pending.add(item);
            }
        }
        // 按地址分组键归并：LinkedHashMap 保留首次出现的顺序（= 原时间序）
        java.util.LinkedHashMap<String, List<PickupCode>> groups =
                new java.util.LinkedHashMap<String, List<PickupCode>>();
        int solo = 0;
        for (PickupCode item : pending) {
            String key = addressKey(item);
            if (key == null) {
                // 各占一个唯一 key：位置跟着时间序走，不再整体沉底
                key = "S:" + (solo++);
            }
            List<PickupCode> group = groups.get(key);
            if (group == null) {
                group = new ArrayList<PickupCode>();
                groups.put(key, group);
            }
            group.add(item);
        }
        List<PickupCode> result = new ArrayList<PickupCode>();
        for (List<PickupCode> group : groups.values()) {
            result.addAll(group);
        }
        result.addAll(taken);
        return result;
    }

    /** 地址分组键：取件点优先，其次详细地址；都没有返回 null */
    private static String addressKey(PickupCode item) {
        if (item.place != null && item.place.trim().length() > 0) {
            return "P:" + item.place.trim();
        }
        if (item.address != null && item.address.trim().length() > 0) {
            return "A:" + item.address.trim();
        }
        return null;
    }

    /**
     * 按给定的码顺序重排「待取」那一段，已取的照旧沉在后面。
     *
     * <p>首页上长按拖动松手后调这个，一次写盘，不逐条挪。</p>
     */
    public static void reorder(Context context, List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return;
        }
        List<PickupCode> list = all(context);
        List<PickupCode> pending = new ArrayList<PickupCode>();
        List<PickupCode> taken = new ArrayList<PickupCode>();
        for (PickupCode item : list) {
            if (item.taken) {
                taken.add(item);
            } else {
                pending.add(item);
            }
        }
        List<PickupCode> ordered = new ArrayList<PickupCode>();
        for (String code : codes) {
            for (int i = 0; i < pending.size(); i++) {
                if (pending.get(i).code.equalsIgnoreCase(code)) {
                    ordered.add(pending.remove(i));
                    break;
                }
            }
        }
        ordered.addAll(pending);
        ordered.addAll(taken);
        save(context, ordered);
    }

    /**
     * 手动挪一格：和相邻的同状态记录交换位置。
     *
     * @param delta -1 上移，+1 下移
     * @return true 真的挪动了（已经在头/尾就返回 false）
     */
    public static boolean move(Context context, String code, int delta) {
        if (code == null || delta == 0) {
            return false;
        }
        List<PickupCode> list = all(context);
        int from = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).code.equalsIgnoreCase(code)) {
                from = i;
                break;
            }
        }
        if (from < 0) {
            return false;
        }
        boolean taken = list.get(from).taken;
        int step = delta > 0 ? 1 : -1;
        int to = -1;
        for (int i = from + step; i >= 0 && i < list.size(); i += step) {
            if (list.get(i).taken == taken) {
                to = i;
                break;
            }
        }
        if (to < 0) {
            return false;
        }
        PickupCode moved = list.remove(from);
        list.add(to, moved);
        save(context, list);
        return true;
    }

    /**
     * 用一整套新数据替换本地列表（备份恢复用）。
     *
     * <p>只保留前 {@link #MAX_ITEMS} 条，写盘成功后才更新内存缓存；
     * 写盘失败返回 false，调用方据此提示「恢复失败」，不会出现「界面上恢复了、
     * 重启后全没了」。</p>
     *
     * @return true 表示真的落盘了
     */
    public static boolean replaceAll(Context context, List<PickupCode> list) {
        List<PickupCode> copy = new ArrayList<PickupCode>();
        if (list != null) {
            for (PickupCode item : list) {
                if (item != null && item.code != null && item.code.length() > 0) {
                    copy.add(item);
                }
                if (copy.size() >= MAX_ITEMS) {
                    break;
                }
            }
        }
        return save(context, copy);
    }

    /** 待取条数，用于首页小红点 */
    public static int pendingCount(Context context) {
        int count = 0;
        for (PickupCode item : all(context)) {
            if (!item.taken) {
                count++;
            }
        }
        return count;
    }

    /**
     * 落盘：先写同目录的临时文件，再 rename 覆盖。
     *
     * <p>以前直接 FileOutputStream 覆盖 codes.json，写到一半进程被杀就会留下半截
     * JSON——下次启动整份记录都读不出来。临时文件 + 原子 rename 保证磁盘上要么是
     * 旧版本、要么是新版本，不会出现第三种。</p>
     *
     * @return true 表示真的写到磁盘了
     */
    private static boolean save(Context context, List<PickupCode> list) {
        JSONArray array = new JSONArray();
        for (PickupCode item : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("code", item.code);
                o.put("time", item.time);
                o.put("taken", item.taken);
                o.put("source", item.source);
                o.put("courier", item.courier);
                o.put("place", item.place);
                o.put("tracking", item.tracking);
                o.put("address", item.address);
                o.put("addrLabel", item.addrLabel);
                o.put("goods", item.goods);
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
            // 写失败就下次再写，不弹窗打扰，但不能假装成功
            android.util.Log.w("FastCode", "save codes failed", e);
        } finally {
            close(out);
        }
        if (written) {
            written = renameOver(temp, target);
        } else {
            temp.delete();
        }
        if (written) {
            // 真的落盘了才换戳——下一次 all() 不必再读一遍文件
            cache = new ArrayList<PickupCode>(list);
            cachePath = target.getPath();
            cacheStamp = stampOf(target);
        } else {
            // 戳作废：下次 all() 强制从文件重读真实内容，避免内存里这份没落盘的
            // 数据被当成"已保存"一直显示到重启（重启后整份丢失）。
            cacheStamp = Long.MIN_VALUE;
        }
        // 数据一变就通知桌面「取件码」小组件重画（读屏存新码、标记已取、编辑、删除都走这里）。
        // 用 try/catch 包着：小组件这条链出任何问题都不能影响存码本身。
        try {
            com.takegai.fastcode.widget.CodesWidgetProvider.refresh(context);
        } catch (Throwable ignored) {
            // 没有小组件 / 组件还没添加时都不算错
        }
        return written;
    }

    /**
     * 用临时文件覆盖正式文件。
     *
     * <p>Android 的 rename 在同一个文件系统内是原子的；个别老设备 / 特殊存储上
     * rename 可能失败，这时退回「按字节拷贝」，至少内容不会丢，只是不再原子。</p>
     */
    static boolean renameOver(File from, File to) {
        if (from.renameTo(to)) {
            return true;
        }
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.getFD().sync();
            return true;
        } catch (IOException e) {
            android.util.Log.w("FastCode", "replace file failed", e);
            return false;
        } finally {
            close(in);
            close(out);
            from.delete();
        }
    }

    private static void close(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }
}
