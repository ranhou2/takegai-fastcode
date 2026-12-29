package com.takegai.fastcode.screen;

import android.content.Context;

import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.code.CodeExtractor;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 屏幕 OCR 出来的码，和最近 30 天短信里的原文对一遍。
 *
 * <p>短信页上的码本来就有两份：屏幕上渲染的像素，和短信库里保存的文本。
 * OCR 会把「12-3-9863」读成「12-5-9863」「12-35-9863」，但短信库里的字是对的。
 * 读屏时顺手查一次短信库，只差一个字符的码按短信原文记，站点/公司也用短信那行，
 * 比从 OCR 的上下文里猜准得多。</p>
 *
 * <p>查询走 shell 的 {@code content query}（和自动回补同一条路），
 * 不需要额外申请 READ_SMS；查不到就返回空，读屏流程照常走 OCR 结果。</p>
 */
final class SmsHints {

    private static final long WINDOW_MS = 30L * 24 * 3600 * 1000;
    private static final long CACHE_MS = 60L * 1000;
    private static final int MAX_ROWS = 300;
    private static final String FILE = "sms_hints.txt";

    private static long loadedAt;
    private static List<Entry> cache;

    private SmsHints() {
    }

    static final class Entry {
        String code;
        String body;
    }

    static final class Match {
        String code;
        String body;
    }

    private static Match of(Entry e) {
        Match m = new Match();
        m.code = e.code;
        m.body = e.body;
        return m;
    }

    /**
     * 给 OCR 码找短信里的原文。完全一样优先，其次只差一个字符、第一段相同。
     */
    static Match match(Context context, String ocr) {
        if (ocr == null || ocr.length() == 0) {
            return null;
        }
        List<Entry> list = load(context);
        if (list.isEmpty()) {
            return null;
        }
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.code.equalsIgnoreCase(ocr)) {
                return of(e);
            }
        }
        String norm = normalize(ocr);
        String head = firstSegment(ocr);
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (e.code.indexOf('-') < 0 || !firstSegment(e.code).equalsIgnoreCase(head)) {
                continue;
            }
            String other = normalize(e.code);
            if (Math.abs(norm.length() - other.length()) <= 1 && oneEditApart(norm, other)) {
                android.util.Log.i("FastCodeScreen",
                        "screen code " + ocr + " matched sms " + e.code);
                return of(e);
            }
        }
        return null;
    }

    private static synchronized List<Entry> load(Context context) {
        long now = System.currentTimeMillis();
        if (cache != null && now - loadedAt < CACHE_MS) {
            return cache;
        }
        List<Entry> out = new ArrayList<Entry>();
        Context app = context.getApplicationContext();
        CaptureMode.Executor exec =
                CaptureMode.executorFor(app, ThemeManager.getScreenMode(app));
        File dir = CaptureMode.shotDir(app);
        if (exec == null || dir == null) {
            cache = out;
            loadedAt = now;
            return out;
        }
        File file = new File(dir, FILE);
        String path = file.getAbsolutePath();
        long since = now - WINDOW_MS;
        String cmd = "rm -f " + path
                + "; content query --uri content://sms/inbox --projection _id:date:address:body"
                + " --where 'date>" + since + "' --sort 'date DESC' > " + path
                + " 2>/dev/null; chmod 666 " + path + " 2>/dev/null";
        try {
            exec.exec(cmd);
        } catch (Throwable t) {
            cache = out;
            loadedAt = now;
            return out;
        }
        String text = readAndDelete(file);
        if (text == null || text.length() == 0) {
            cache = out;
            loadedAt = now;
            return out;
        }
        String[] rows = text.split("Row:");
        int parsed = 0;
        for (int i = 0; i < rows.length && parsed < MAX_ROWS; i++) {
            int bi = rows[i].indexOf("body=");
            if (bi < 0) {
                continue;
            }
            String body = rows[i].substring(bi + 5).trim();
            if (body.length() == 0
                    || (!body.contains("取件") && !body.contains("取货") && !body.contains("提货"))) {
                continue;
            }
            parsed++;
            List<String> codes = CodeExtractor.extractAll(body);
            if (codes == null) {
                continue;
            }
            for (int j = 0; j < codes.size(); j++) {
                Entry e = new Entry();
                e.code = codes.get(j);
                e.body = body;
                out.add(e);
            }
        }
        cache = out;
        loadedAt = now;
        android.util.Log.i("FastCodeScreen", "sms hints: rows=" + parsed + ", codes=" + out.size());
        return out;
    }

    private static String readAndDelete(File f) {
        if (f == null || !f.exists()) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String s;
            while ((s = reader.readLine()) != null) {
                sb.append(s).append('\n');
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (f.exists()) {
                f.delete();
            }
        }
    }

    private static String normalize(String code) {
        return code.replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
    }

    private static String firstSegment(String code) {
        int i = code.indexOf('-');
        return i < 0 ? code : code.substring(0, i);
    }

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
