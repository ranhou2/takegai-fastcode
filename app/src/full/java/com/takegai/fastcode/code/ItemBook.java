package com.takegai.fastcode.code;

import android.content.Context;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * 预设物品：编辑取件码时点一下就填上「快递 / 生鲜 / 药」这类常用词。
 *
 * <p>第一次用内置一小串常用词，用户自己敲过的新词保存时会自动收进来，
 * 下次就能直接点；长按预设胶囊可以删掉不要的。</p>
 *
 * <p>只存本机 {@code files/items.json}，不联网、不上传、不参与备份。</p>
 */
public final class ItemBook {

    private static final String FILE_NAME = "items.json";
    /** 最多留这么多：预设是快捷入口，不是词库，太多要横向翻半天 */
    public static final int MAX_ITEMS = 14;
    /** 物品名最长几个字：列表和胶囊都只有一行，太长了直接截断没意义 */
    public static final int MAX_LEN = 8;

    /** 还没自定义过时的内置预设 */
    private static final String[] DEFAULTS = {
            "快递", "生鲜", "水果", "零食", "日用品", "药品", "衣服", "文件"
    };

    private ItemBook() {
    }

    private static List<String> cache;
    private static String cachePath;
    private static long cacheStamp = Long.MIN_VALUE;

    private static long stampOf(File f) {
        return f.exists() ? (f.lastModified() * 31L + f.length()) : -1L;
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** 全部预设物品，用户最近用过 / 存过的在前 */
    public static List<String> all(Context context) {
        File f = file(context);
        long stamp = stampOf(f);
        if (cache != null && stamp == cacheStamp && f.getPath().equals(cachePath)) {
            return new ArrayList<String>(cache);
        }
        List<String> list = new ArrayList<String>();
        if (!f.exists()) {
            // 没存过就用内置那串，用户一改就落到文件里，之后以内置以外的为准
            for (int i = 0; i < DEFAULTS.length; i++) {
                list.add(DEFAULTS[i]);
            }
            cache = list;
            cachePath = f.getPath();
            cacheStamp = stamp;
            return new ArrayList<String>(list);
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
                String name = array.optString(i, "").trim();
                if (name.length() > 0 && !list.contains(name)) {
                    list.add(name);
                }
            }
        } catch (Exception ignored) {
            // 文件坏了就当没自定义过，回到内置预设；原始副本照旧留一份
            CodeStore.preserveCorrupt(f);
            for (int i = 0; i < DEFAULTS.length; i++) {
                list.add(DEFAULTS[i]);
            }
        } finally {
            close(in);
        }
        cache = list;
        cachePath = f.getPath();
        cacheStamp = stamp;
        return new ArrayList<String>(list);
    }

    /**
     * 把一个物品名收进预设（保存时顺手调用）。
     *
     * <p>已经在里面就把它挪到最前面——用得多的自然排在前面，不用另外做排序。</p>
     *
     * @return 归一化后的物品名；空串表示没记
     */
    public static String remember(Context context, String raw) {
        String name = clean(raw);
        if (name.length() == 0) {
            return "";
        }
        List<String> list = all(context);
        int at = list.indexOf(name);
        if (at == 0) {
            return name;
        }
        if (at > 0) {
            list.remove(at);
        }
        list.add(0, name);
        while (list.size() > MAX_ITEMS) {
            list.remove(list.size() - 1);
        }
        save(context, list);
        return name;
    }

    /** 删掉一条预设；内置的也照样删得掉（下次不会再冒出来） */
    public static void remove(Context context, String name) {
        String key = clean(name);
        if (key.length() == 0) {
            return;
        }
        List<String> list = all(context);
        if (list.remove(key)) {
            save(context, list);
        }
    }

    /** 去掉首尾空白，过长的截到 {@link #MAX_LEN} 个字 */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String name = raw.trim();
        if (name.length() > MAX_LEN) {
            name = name.substring(0, MAX_LEN);
        }
        return name;
    }

    private static boolean save(Context context, List<String> list) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < list.size(); i++) {
            array.put(list.get(i));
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
            android.util.Log.w("FastCode", "save item book failed", e);
        } finally {
            close(out);
        }
        if (written) {
            written = CodeStore.renameOver(temp, target);
        } else {
            temp.delete();
        }
        if (written) {
            cache = new ArrayList<String>(list);
            cachePath = target.getPath();
            cacheStamp = stampOf(target);
        } else {
            cacheStamp = Long.MIN_VALUE;
        }
        return written;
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
