package com.takegai.fastcode.screen;

import android.content.Context;

import com.takegai.fastcode.ThemeManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 借 shell 身份跑一次 {@code uiautomator dump}，把当前屏幕的<b>节点文字</b>读回来。
 *
 * <p>为什么需要它：Shizuku / Root 模式以前只走 OCR 截图。短信这种原生界面，
 * 文字层本来就是 100% 准确的（取货码 5-5-4603、妈妈驿站…一个字不差），
 * 可 OCR 在小字号下会把 23 认成 25、34 认成 54、把「请凭」认成「请任」。
 * 既然这两条模式本来就有 shell 权限，就别白扔那条又准又快的通道：</p>
 *
 * <ol>
 *   <li>先用 {@code uiautomator dump} 读节点文字，抽到码就直接用，整段几十毫秒；</li>
 *   <li>文字层没码（WebView、自绘列表、图片里的码）才回落到截屏 OCR。</li>
 * </ol>
 *
 * <p>读回来的 XML 里会混进本应用自己的悬浮按钮/界面，按 package 排除掉，
 * 免得「读这一屏」这几个字被当成屏幕内容。</p>
 */
final class UiTextDump {

    private static final String FILE_NAME = "ui_text_dump.xml";

    private static final Pattern NODE = Pattern.compile("<node\\b[^>]*>");
    private static final Pattern ATTR = Pattern.compile("\\s(?:text|content-desc)=\"([^\"]*)\"");
    private static final Pattern PKG = Pattern.compile("\\bpackage=\"([^\"]*)\"");
    private static final Pattern ENTITY =
            Pattern.compile("&(#\\d+|#[xX][0-9a-fA-F]+|amp|lt|gt|quot|apos);");

    private UiTextDump() {
    }

    /**
     * 读当前屏幕的节点文字；拿不到（没权限、命令失败、屏幕在动）时返回 null，
     * 由调用方回落 OCR。返回的字符串每行一个节点文字，顺序与界面大致一致。
     *
     * <p>两种 shell 身份互为后备：某些 ROM 上 root 身份跑 uiautomator 会卡在
     * 「注册 UiAutomation」那一步，而 Shizuku 的 shell 身份正常（反过来也可能）。
     * 先试用户选的那条，不行再试另一条，都不行就老实回落 OCR。</p>
     */
    static String read(Context context, int mode) {
        File dir = CaptureMode.shotDir(context);
        if (dir == null) {
            return null;
        }
        File file = new File(dir, FILE_NAME);
        String selfPackage = context.getPackageName();

        int shizuku = ThemeManager.MODE_SHIZUKU;
        int root = ThemeManager.MODE_ROOT;
        int[] order;
        if (mode == shizuku) {
            order = new int[]{shizuku, root};
        } else if (mode == root) {
            order = new int[]{root, shizuku};
        } else {
            return null;   // 无障碍模式由 HarvestService 直接读节点，用不着这里
        }
        for (int i = 0; i < order.length; i++) {
            CaptureMode.Executor executor = CaptureMode.executorFor(context, order[i]);
            if (executor == null) {
                continue;
            }
            String text = dumpOnce(executor, file, selfPackage);
            if (text != null && text.length() > 0) {
                return text;
            }
        }
        return null;
    }

    /**
     * 用某个执行器跑一次带超时的 uiautomator dump。
     *
     * <p>{@code timeout 7} 是硬保险：uiautomator 要等所有窗口 idle，遇到一个
     * 一直不肯 idle 的窗口就会永远卡住，而执行器那边还在 readLine()/waitFor()
     * 上死等。命令层超时会把进程杀掉、管道关闭，Java 侧自然就返回了。</p>
     *
     * <p>输出全部重定向到 /dev/null，免得 uiautomator 往 stdout/stderr 写东西
     * 把管道堵住；校验文件里确实有完整的 hierarchy，避免用到被 timeout 截断的半截文件。</p>
     */
    private static String dumpOnce(CaptureMode.Executor executor, File file, String selfPackage) {
        String path = file.getAbsolutePath();
        String cmd = "rm -f " + path
                + "; timeout 7 uiautomator dump " + path + " >/dev/null 2>&1"
                + "; chmod 666 " + path + " 2>/dev/null";
        long start = android.os.SystemClock.uptimeMillis();
        executor.exec(cmd);
        try {
            if (!file.exists() || file.length() < 64 || file.length() > 1024 * 1024) {
                return null;
            }
            // 先 rm -f 过，还留着的只能是本次新写的；再挡一道旧文件
            if (file.lastModified() < System.currentTimeMillis() - 15000L) {
                return null;
            }
            String xml = new String(readAll(file), "UTF-8");
            if (xml.indexOf("<hierarchy") < 0 || xml.indexOf("</hierarchy>") < 0) {
                return null;   // 被超时截断的半截文件，不能用
            }
            android.util.Log.i("FastCodeScreen", "ui dump ok in "
                    + (android.os.SystemClock.uptimeMillis() - start) + "ms ("
                    + xml.length() + " chars)");
            return parse(selfPackage, xml);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "read ui dump failed", t);
            return null;
        } finally {
            try {
                file.delete();
            } catch (Throwable ignored) {
                // 删不掉也没关系，下次开头会 rm -f
            }
        }
    }

    private static String parse(String selfPackage, String xml) {
        StringBuilder sb = new StringBuilder();
        Matcher nodes = NODE.matcher(xml);
        while (nodes.find()) {
            String tag = nodes.group();
            Matcher pkg = PKG.matcher(tag);
            if (pkg.find() && selfPackage.equals(unescape(pkg.group(1)))) {
                // 本应用自己的窗口（悬浮按钮、主界面）不算「屏幕上要认的内容」
                continue;
            }
            Matcher attr = ATTR.matcher(tag);
            while (attr.find()) {
                String value = unescape(attr.group(1)).trim();
                if (value.length() > 0) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(value);
                }
            }
        }
        return sb.toString();
    }

    /** uiautomator 会把引号、&amp;、emoji 转义掉，得还原成原文再交给抽码规则 */
    private static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String e = m.group(1);
            String rep;
            if (e.startsWith("#x") || e.startsWith("#X")) {
                rep = codePoint(Integer.parseInt(e.substring(2), 16));
            } else if (e.startsWith("#")) {
                rep = codePoint(Integer.parseInt(e.substring(1)));
            } else if ("amp".equals(e)) {
                rep = "&";
            } else if ("lt".equals(e)) {
                rep = "<";
            } else if ("gt".equals(e)) {
                rep = ">";
            } else if ("quot".equals(e)) {
                rep = "\"";
            } else if ("apos".equals(e)) {
                rep = "'";
            } else {
                rep = m.group(0);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(rep));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String codePoint(int cp) {
        try {
            return new String(Character.toChars(cp));
        } catch (Throwable t) {
            return "";
        }
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }
}
