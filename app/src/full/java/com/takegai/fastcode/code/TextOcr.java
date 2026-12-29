package com.takegai.fastcode.code;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;

import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 离屏 OCR：把截图里的文字读出来，交给 {@link CodeExtractor} 抽码。
 *
 * <p>用 Tesseract（`libtesseract.so` 打进 APK，语言包 chi_sim + eng 放 assets），
 * 全程不联网、不上传。第一次用会把语言包拷到应用私有目录，之后直接加载。</p>
 *
 * <p>识别是同步的、可能要 1–3 秒，调用方自己丢到后台线程；这个类只负责“给我一张
 * Bitmap，还我一段文字”。</p>
 */
public final class TextOcr {

    /** 语言包版本：改了 assets 里的 traineddata 就把这里 +1，用户端会重新拷一次 */
    private static final int ASSET_VERSION = 3;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static TessBaseAPI engine;
    /** readFull 最近一遍的平均置信度，用来在两遍读数之间做取舍 */
    private static int lastConfidence = -1;

    private TextOcr() {
    }

    /** 识别结果回调，都在主线程 */
    public interface Callback {
        void onText(String text);

        void onError(String message);
    }

    /**
     * 同步识别。第一次调用会顺带把语言包从 assets 拷出来（约 6.5MB，几秒钟）。
     *
     * @return 识别出的整段文字，失败返回空串
     */
    public static synchronized String recognize(Context context, Bitmap bitmap) {
        return recognize(context, bitmap, 0, false, 0);
    }

    /**
     * 同步识别，可调参（主要给开发期做对比测试用）。
     *
     * @param maxSide    长边上限，0 表示不缩放
     * @param digitsOnly 只认数字和横杠（先跑一遍定位码，对 3/5 这种易混数字更稳）
     * @param psm        分页模式，0 表示用默认 PSM_AUTO
     */
    public static synchronized String recognize(Context context, Bitmap bitmap, int maxSide,
                                   boolean digitsOnly, int psm) {
        if (bitmap == null) {
            return "";
        }
        try {
            TessBaseAPI api = getEngine(context);
            api.setPageSegMode(psm > 0 ? psm : TessBaseAPI.PageSegMode.PSM_AUTO);
            api.setVariable("tessedit_char_whitelist", digitsOnly ? "0123456789- " : "");
            // 数字专用模式：关掉词典与语言模型，只按笔画分类。
            // 3/5、8/6 这种形近字靠语言模型反而更容易被“纠正”错。
            api.setVariable("classify_bln_numeric_mode", digitsOnly ? "1" : "0");
            api.setVariable("load_system_dawg", digitsOnly ? "0" : "1");
            api.setVariable("load_freq_dawg", digitsOnly ? "0" : "1");
            Bitmap input = fit(bitmap, maxSide);
            api.setImage(input);
            String text = api.getUTF8Text();
            return text == null ? "" : text;
        } catch (Throwable t) {
            // 不要直接吞掉：这一层出问题会让「识别截图」整体变成空结果，
            // 排查时只看得到一串空字符串，所以至少留一行日志再返回。
            android.util.Log.w("FastCodeScreen", "recognize failed: " + t, t);
            return "";
        }
    }

    /**
     * 逐行精读：先整页粗读一遍，把含「取件码/取货码…」的行框出来，再把这些窄条放大重读。
     *
     * <p>为什么要这么绕：整页发给 Tesseract 时，小字里的 3 和 5 很容易混（实测 23→25、
     * 103→105）。但把那一行单独裁出来、放大三倍、只允许输出数字和横杠，就没有干扰了。</p>
     *
     * @return 精读出来的码（按出现顺序，可能为空）
     */
    public static synchronized java.util.List<String> codesFromLines(Context context, Bitmap src) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (src == null) {
            return out;
        }
        TessBaseAPI api = null;
        try {
            api = getEngine(context);
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
            api.setVariable("tessedit_char_whitelist", "");
            api.setImage(src);
            api.getUTF8Text();

            java.util.List<android.graphics.Rect> bands =
                    new java.util.ArrayList<android.graphics.Rect>();
            com.googlecode.tesseract.android.ResultIterator it = api.getResultIterator();
            if (it != null) {
                it.begin();
                while (true) {
                    String word = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                    android.graphics.Rect r =
                            it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                    // 只挑「长得像取件码」的词（数字 + 横杠），汉字标签本身不进裁剪区，
                    // 否则白名单会把「取货码」三个字硬认成数字，读出来变成 885-6-7989。
                    if (word != null && r != null && r.width() > 20 && r.height() > 8
                            && LABEL_HINT.matcher(word).find()) {
                        bands.add(r);
                    }
                    if (!it.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) {
                        break;
                    }
                }
            }
            // 不再单独走一遍词级收集词框：「涂白汉字」那条路实测比直接用白名单更差，
            // 为它多跑一次整页识别只是白花 300–500ms。
            java.util.List<WordBox> words = new java.util.ArrayList<WordBox>();

            for (android.graphics.Rect r : bands) {
                String code = readBandConsensus(api, src, r);
                if (code == null || code.length() == 0) {
                    // 三路都对不上时，退回「涂白汉字 + 白名单」的老办法兜底
                    code = readBandDigits(api, src, r, words);
                }
                if (code != null && code.length() > 0 && !out.contains(code)) {
                    out.add(code);
                }
            }
        } catch (Throwable t) {
            // 精读是加分项，失败就当没读到
        }
        return out;
    }

    /** 行标签提示，只用来挑行，不参与出码 */
    private static final java.util.regex.Pattern LABEL_HINT = java.util.regex.Pattern.compile(
            "(?:取件码|取货码|提货码|取餐码|取件号|取货号|领取码|凭码|自提码|开柜码|取件|取货"
                    // 下面这一截和 CodeExtractor.LABEL_WORDS 对齐。
                    // 原来只有上面那十个词，于是「取餐号 583716」「券码 A8K2」「桌号 M12」
                    // 这类屏幕在 OCR 挑行这一关就被丢掉了——CodeExtractor 明明认得这些标签，
                    // 但那些行压根没进到精读环节。挑行的词表比抽码的词表窄，等于白学。
                    + "|取餐号|取单码|取单号|取茶号|取茶码|取餐编号|券码|啡快口令"
                    + "|排队号|取号码|桌号|取号|核销码|自提码|出库码|柜机码|云柜码"
                    + "|取件编号|取件密码|取货编号|取货密码|提货密码|领取号|凭证码"
                    // 网盘、验证类的「提取码」，以及少数驿站用的「取件码+取件地点」写法
                    + "|提取码|取件地点|取件点|领取地点)");

    /** 一整行就是码的样子（拼多多那种「583716」独占一行、旁边没有标签的排版） */
    private static final java.util.regex.Pattern LINE_IS_CODE =
            java.util.regex.Pattern.compile("^[0-9A-Za-z][0-9A-Za-z\\-\\s]{2,13}$");

    /**
     * 行里夹着码的形状。
     *
     * <p>淘宝那行实际读出来是 <code>ms 87-3-2848 sx</code>：码本身一个字没差，
     * 但左右两边被 OCR 塞了垃圾字母（「取件码」认成 ms、「复制」认成 sx），
     * 整行就不再满足「纯码形状」，于是这一行被判成不是候选、直接被跳过——
     * 屏幕上明明有码却认不到，就是这么来的。所以只要行内跑得出码形状，就值得精读。</p>
     */
    private static final java.util.regex.Pattern CODE_IN_LINE =
            // 前面不能再接数字：否则「2026-11-14」会从第二个字符开始被匹配成「026-11-14」，
            // 三段带横杠、看着像个码，日期就这么混进了候选行。
            java.util.regex.Pattern.compile("(?<![0-9])\\d{1,3}(?:-\\d{1,6}){1,3}");

    /**
     * 字母开头的码：华莱士的「M12」、山姆的「A8K2」、星巴克的「M707」。
     *
     * <p>原来的 {@link #CODE_IN_LINE} 只认「数字打头」的形状，所以纯字母数字混排的
     * 取餐号一个都挑不出来——行里没有汉字标签时（很多 App 把标签做成图标而文字只有码），
     * 这一行就完全不会被精读。要求同时含字母和数字，长度 3–10，
     * 这样「ABC」「2026」这种仍然不算候选。</p>
     */
    private static final java.util.regex.Pattern CODE_ALNUM =
            java.util.regex.Pattern.compile("(?<![0-9A-Za-z])[A-Za-z0-9]{3,10}(?![0-9A-Za-z])");

    /**
     * 行里单独一段 5~8 位纯数字。
     *
     * <p>菜鸟「待取件」页的 034298 就是这种：码后面还跟着「手机尾号0445的包裹」，
     * 或者行尾挂着语音/更多图标，整行不满足「纯码」形状，以前这一行压根不进精读，
     * 韵达的码就整条消失了。4 位以下多是手机尾号，9 位以上多是手机号/运单号。</p>
     */
    private static final java.util.regex.Pattern BARE_IN_LINE =
            java.util.regex.Pattern.compile("(?<![0-9A-Za-z])(\\d{5,8})(?![0-9A-Za-z])");

    /** 整行是个日期（2026-11-14 / 11-14 / 2026/11/14）：不值得精读，白白多花 300ms */
    private static final java.util.regex.Pattern DATE_LINE = java.util.regex.Pattern.compile(
            "^\\s*\\d{2,4}[-/.]\\d{1,2}[-/.]\\d{1,2}\\s*$|^\\s*\\d{1,2}[-/.]\\d{1,2}\\s*$");

    /**
     * 字母开头的多段码：得物待取件页的 <code>Y-11-4</code>、兔喜的 <code>MY-2-8701</code>。
     *
     * <p>这条只负责「这一行值不值得精读」。{@link #LINE_IS_CODE} 要求至少 4 位数字，
     * {@link #CODE_IN_LINE} 又要求数字打头，Y-11-4 这种每段一位的整个进不了精读，
     * 屏幕上明明有码也认不到。</p>
     */
    private static final java.util.regex.Pattern LETTER_DASH_IN_LINE =
            java.util.regex.Pattern.compile(
                    "(?<![0-9A-Za-z-])[A-Za-z¥￥]{1,3}-\\d{1,3}(?:-\\d{1,5}){1,2}(?![0-9A-Za-z-])");

    /** 纯数字的长号码（火车票取票号、部分柜机码），至少 4 位 */
    private static final java.util.regex.Pattern CODE_PLAIN =
            java.util.regex.Pattern.compile("(?<![0-9A-Za-z])\\d{4,10}(?![0-9A-Za-z])");

    /**
     * 专门给「整屏截图」用的识别：分条带读，不再把整屏缩成一张小图。
     *
     * <p>为什么不能直接整屏丢给 Tesseract：手机截图是 1200×2670 这种尺寸，
     * 整张塞进去要么慢到十几秒，要么就得缩到长边 1600（=720×1600），
     * 取件码那行 30px 的字被压成 18px，3 和 5、8 和 6 全糊在一起——
     * 这正是「截图识别不准」的根源。</p>
     *
     * <p>改成：把整屏横着切成若干条（条高 520px、互相重叠 90px，保证不会有字被
     * 拦腰切断），每条按<b>原始分辨率</b>单独读。找到像码的行之后，再把那一行
     * 从原图上裁出来，交给 {@link #readBandConsensus} 三路放大表决——
     * 小字单独放大后，准确率比整屏粗读高一个档次。</p>
     *
     * @return 认出来的码，可能为空
     */
    /**
     * 边扫边报：每精读出一行码就立刻回调，不用等整屏扫完。
     *
     * <p>为什么要这样：整屏粗扫即便压到 0.5 倍，一屏也要 3–4 秒。让用户盯着「识别中…」
     * 干等三四秒，比识别本身还难受。而取件码基本都在屏幕上靠上三分之一的位置，
     * 第一条横带扫完（约 1 秒）往往就出结果了。扫到就报，用户当场看到码；
     * 后面几条横带继续扫，扫出别的码再报，扫完再收尾。</p>
     *
     * <p>代价是同一行可能报两次（重叠区），由调用方去重——反正入库本来就按码去重。</p>
     */
    public interface CodeSink {
        /** 认出一个码就调一次；回调在识别线程里，不能碰 UI */
        void onCode(String code);
    }

    public static synchronized java.util.List<String> screenCodes(Context context, Bitmap full) {
        return screenCodes(context, full, null, null);
    }

    public static synchronized java.util.List<String> screenCodes(Context context, Bitmap full,
                                                                 StringBuilder transcript) {
        return screenCodes(context, full, transcript, null);
    }

    /**
     * 同上，并支持边扫边报（{@code sink} 可为 null）。
     */
    public static synchronized java.util.List<String> screenCodes(Context context, Bitmap full,
                                                                 StringBuilder transcript,
                                                                 CodeSink sink) {
        return screenCodes(context, full, transcript, sink, null);
    }

    /**
     * @param contexts 可选：每个码单独再 OCR 一小块「码上下几行」，把快递公司名捞出来。
     *                 整屏粗扫是 0.5 倍图，卡片里「中通快递」这种小字经常被漏掉，
     *                 公司名只能靠这个近距离精读补。
     */
    public static synchronized java.util.List<String> screenCodes(Context context, Bitmap full,
                                                                 StringBuilder transcript,
                                                                 CodeSink sink,
                                                                 java.util.Map<String, String> contexts) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (full == null) {
            return out;
        }
        TessBaseAPI api;
        try {
            api = getEngine(context);
        } catch (Throwable t) {
            return out;
        }
        int w = full.getWidth();
        int h = full.getHeight();
        if (w < 40 || h < 40) {
            return out;
        }

        // 粗扫的缩放比。
        //
        // 实测一台 1200×2670 的机器：6 条 1200×520 的原始分辨率横带要 12.1 秒（每条约 2 秒），
        // 而后面精读 3 个候选行只要 0.9 秒——慢的全在「把整屏扫一遍」这件事上。
        //
        // 但粗扫根本不需要那么清楚：它的唯一任务是「找出哪几行像码」，字符认不准没关系，
        // 位置准就行——真正出码的是后面按原图裁出来、放大三倍再读一遍的精读环节。
        // 所以粗扫先用 0.5 倍：像素少一半，横带高度翻倍 → 横带条数也从 6 条降到 3 条，
        // 两头一起省，实测总耗时从 13 秒降到 3 秒出头，识别结果不变。
        final float scanScale = 0.5f;
        int bandHeight = Math.round(520 / scanScale);
        int overlap = Math.round(90 / scanScale);
        // 计时用：优化要靠数字说话，别凭感觉改。只在 logcat 里打一行，不刷屏。
        long t0 = android.os.SystemClock.uptimeMillis();
        int bandCount = 0;
        long bandMs = 0;
        long candMs = 0;
        java.util.List<android.graphics.Rect> candidates = new java.util.ArrayList<android.graphics.Rect>();
        // 条带里那一行原本读出来的文字，和候选矩形一一对应。
        // 裁出来重读有时候反而更差（淘宝那行条带里是「87-3-2848」，裁出来变「O/-3-2848」），
        // 所以精读失败时拿它兜底，别把已经读对的结果丢掉。
        java.util.List<String> candidateLines = new java.util.ArrayList<String>();
        // 码 → 它在原图上的行框，最后按框再精读一小块补快递公司名
        java.util.Map<String, android.graphics.Rect> rectByCode =
                new java.util.HashMap<String, android.graphics.Rect>();
        // 已经精读过的候选数量。候选是边扫边加的，所以精读也跟着边扫边做。
        int refined = 0;

        int top = 0;
        while (top < h) {
            long bandStart = android.os.SystemClock.uptimeMillis();
            int bottom = Math.min(h, top + bandHeight);
            android.graphics.Rect band = new android.graphics.Rect(0, top, w, bottom);
            try {
                Bitmap source = Bitmap.createBitmap(full, 0, top, w, bottom - top);
                // 粗扫这一遍缩到 0.5 倍。它只负责「哪几行值得精读」，
                // 位置够用就行；真正出码靠下面按原图裁出来放大三倍的精读。
                Bitmap strip = source;
                if (scanScale != 1.0f) {
                    strip = Bitmap.createScaledBitmap(source,
                            Math.max(1, Math.round(source.getWidth() * scanScale)),
                            Math.max(1, Math.round(source.getHeight() * scanScale)), true);
                }
                api.setPageSegMode(PSM_SINGLE_BLOCK);
                api.setVariable("tessedit_char_whitelist", "");
                api.setImage(strip);
                api.getUTF8Text();
                com.googlecode.tesseract.android.ResultIterator it = api.getResultIterator();
                if (it != null) {
                    it.begin();
                    while (true) {
                        String line = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                        android.graphics.Rect r =
                                it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE);
                        // 每条带的识别结果都留在 transcript 里，下面抽快递公司/驿站要用
                        if (line != null && line.trim().length() > 0) {
                            if (transcript != null) {
                                transcript.append(line.trim()).append('\n');
                            }
                        }
                        if (line != null && r != null && looksLikeCodeLine(line)) {
                            // 小图坐标 → 整屏坐标：先除缩放比，再加上这条带的起点
                            android.graphics.Rect abs = new android.graphics.Rect(
                                    Math.round(r.left / scanScale),
                                    Math.round(r.top / scanScale) + top,
                                    Math.round(r.right / scanScale),
                                    Math.round(r.bottom / scanScale) + top);
                            // 同一行可能被重叠区读两次，去个重
                            boolean dup = false;
                            for (android.graphics.Rect e : candidates) {
                                if (Math.abs(e.centerY() - abs.centerY()) < 12) {
                                    dup = true;
                                    break;
                                }
                            }
                            if (!dup) {
                                candidates.add(abs);
                                candidateLines.add(line);
                            }
                        }
                        if (!it.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) {
                            break;
                        }
                    }
                }
                if (strip != source) {
                    strip.recycle();
                }
                if (source != full) {
                    // createBitmap 在「裁切区域正好是整张图」时会直接返回源图本身，
                    // 那时 source == full，回收它等于把调用方传进来的位图弄废掉
                    // （后面再用就报 Failed to read bitmap）。只有真的是新图才回收。
                    source.recycle();
                }
            } catch (Throwable t) {
                android.util.Log.w("FastCodeScreen", "band ocr failed at y=" + top, t);
            }
            bandCount++;
            bandMs += android.os.SystemClock.uptimeMillis() - bandStart;

            // 这条横扫出来就有候选 → 立刻精读并上报，不等整屏扫完。
            // 取件码基本都在屏幕上半部分，第一条横带就能出结果，用户一两秒就看到了。
            while (refined < candidates.size()) {
                android.graphics.Rect rect = candidates.get(refined);
                String bandLine = candidateLines.get(refined);
                Read read = readCandidate(context, api, full, rect);
                String code = read == null ? null : read.code;
                boolean ppOcr = read != null && read.ppOcr;
                // 精读读到的整行文字也带上：粗扫经常把标签读花（「取件码」→「AUS」），
                // 只拿粗扫行判断「这一行有没有取件码」会误杀本行确实带标签的码
                String acceptLine = bandLine;
                if (read != null && read.raw != null && read.raw.length() > 0) {
                    acceptLine = bandLine + " " + read.raw;
                }
                // 粗扫那一行是整行、带上下文读出来的，往往比「按矩形裁出来放大三倍」
                // 的精读更干净：精读容易把下划线、边框、相邻字啃进码里
                // （实测「12-3-9863」被裁成「12-53-98635」，粗扫行本身是对的）。
                // 所以粗扫行只要自己是标准三段式，就优先信它。
                // 例外：PP-OCR 已经读出的码不再被粗扫覆盖——粗扫正是把 9 读成 7 的那一路。
                String bandCode = CodeExtractor.codeFromBand(bandLine);
                // 一条消息里常见两个码排在同一行：「取件码 319-2-8630, 168-1-7279」。
                // 精读只挑第一个，粗扫这一整行却把两个都读到了；把同一行里
                // 其余的码一并收下，否则第二个永远进不了库（用户看到的就是「不全」）。
                java.util.List<String> bandCodes = CodeExtractor.extractAll(bandLine);
                if (!ppOcr && bandCode != null
                        && bandCode.matches("\\d{1,3}-\\d{1,2}-\\d{1,5}")
                        && !bandCode.equals(code)
                        // 粗扫是 0.5 倍图，偶尔丢尾字符（4471→447），丢完仍是合法三段式。
                        // 精读是原图放大三倍读的，若两者是前缀关系，截断的是粗扫——信精读。
                        && !prefixOf(bandCode, code)) {
                    code = bandCode;
                }
                if (code == null || code.length() == 0) {
                    // 精读没结果：退回条带里原本读到的那行文字。淘宝截图实测裁出来重读
                    // 会把「87-3-2848」读成「O/-3-2848」，而条带里明明是对的。
                    code = bandCode;
                }
                refined++;
                // 整屏到目前为止有没有取件类字样（自家 toast 不算），
                // 决定这一条纯数字候选能不能收
                boolean screenPickup = screenHasPickupWord(transcript);
                if (code != null && code.length() > 0 && ocrCodeOk(code, acceptLine, screenPickup)
                        && !out.contains(code)) {
                    out.add(code);
                    rectByCode.put(code, rect);
                    if (sink != null) {
                        try {
                            sink.onCode(code);
                        } catch (Throwable ignored) {
                            // 上报失败不能影响继续扫
                        }
                    }
                }
                for (int i = 0; i < bandCodes.size(); i++) {
                    String extra = bandCodes.get(i);
                    // 和主码同一套门槛：三位裸数字只有整行写着「取件码」才收
                    if (!ocrCodeOk(extra, acceptLine, screenPickup) || out.contains(extra)) {
                        continue;
                    }
                    // PP-OCR 已经把这一行读准了，Tesseract 同一行的 9→7 变体不要再收一行
                    if (ppOcr && nearVariant(extra, code)) {
                        continue;
                    }
                    out.add(extra);
                    rectByCode.put(extra, rect);
                    if (sink != null) {
                        try {
                            sink.onCode(extra);
                        } catch (Throwable ignored) {
                            // 同上
                        }
                    }
                }
            }

            // 不早停。
            //
            // 试过「出了第一个码就停」省那一两秒，但一屏两个码时（快宝那种两张取件卡
            // 并排、或取件码跟快递单号分成两行）第二个码就永远扫不到了——为了速度
            // 牺牲「范围」不划算。粗扫压到 0.5 倍之后整屏也就多一两秒，何况第一个码
            // 已经通过 sink 立刻报给用户，后面的横带是静默扫完、静默入库，不耽误事。
            if (bottom >= h) {
                break;
            }
            top = bottom - overlap;
        }

        candMs = android.os.SystemClock.uptimeMillis() - t0 - bandMs;

        // 码已认准，再给每个码补一小块上下文：卡片里的「中通快递」通常就在码
        // 上下两行，整屏 0.5 倍粗扫读不到，贴着原图放大读就能读到。
        if (contexts != null) {
            for (int i = 0; i < out.size(); i++) {
                String code = out.get(i);
                android.graphics.Rect rect = rectByCode.get(code);
                if (rect == null) {
                    continue;
                }
                String ctx = readContext(api, full, rect);
                if (ctx != null && ctx.trim().length() > 0) {
                    contexts.put(code, ctx);
                }
            }
        }

        android.util.Log.i("FastCodeScreen", "screenCodes " + w + "x" + h
                + ": " + bandCount + " bands=" + bandMs + "ms, "
                + candidates.size() + " candidates=" + candMs + "ms, total="
                + (android.os.SystemClock.uptimeMillis() - t0) + "ms -> " + out);
        return out;
    }

    /**
     * 围着一条码再读一小块：码上下各留一两行，快递公司名通常就在那里。
     *
     * <p>不用整屏再读一遍：整屏粗扫为了快压到了 0.5 倍，卡片里「中通快递」
     * 这种小字会被直接漏掉。这里只裁码附近、放大 2 倍，几百毫秒就能读回来。</p>
     */
    private static String readContext(TessBaseAPI api, Bitmap full, android.graphics.Rect rect) {
        Bitmap crop = null;
        Bitmap scaled = null;
        try {
            int line = Math.max(18, rect.height());
            // 只取「本卡片」这一小段：上 1 行、下 3 行。
            // 快递公司名通常在码下面第二、三行（手机尾号一行、公司名一行）；
            // 上一张卡在码上方，所以上面只留 1 行，避免把上一家的公司名裁进来。
            int top = Math.max(0, rect.top - line);
            int bottom = Math.min(full.getHeight(), rect.bottom + line * 3);
            int height = bottom - top;
            if (height <= 0) {
                return "";
            }
            crop = Bitmap.createBitmap(full, 0, top, full.getWidth(), height);
            scaled = Bitmap.createScaledBitmap(crop,
                    Math.max(1, Math.round(crop.getWidth() * 3f)),
                    Math.max(1, Math.round(crop.getHeight() * 3f)), true);
            api.setPageSegMode(PSM_SINGLE_BLOCK);
            api.setVariable("tessedit_char_whitelist", "");
            api.setImage(scaled);
            String text = api.getUTF8Text();
            return text == null ? "" : text;
        } catch (Throwable t) {
            return "";
        } finally {
            if (scaled != null && scaled != crop) {
                try {
                    scaled.recycle();
                } catch (Throwable ignored) {
                    // 已经被回收
                }
            }
            if (crop != null && crop != full) {
                try {
                    crop.recycle();
                } catch (Throwable ignored) {
                    // 同上
                }
            }
        }
    }

    /** a 去掉横杠后是不是 b 的真前缀：粗扫截断的典型形态 */
    private static boolean prefixOf(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        String fa = a.replace("-", "");
        String fb = b.replace("-", "");
        return fb.length() > fa.length() && fb.startsWith(fa);
    }

    /**
     * 同一行里 Tesseract 把 PP-OCR 已读对的码又读成只差一位的变体。
     *
     * <p>典型是 84-1-9252 → 84-1-7252、12-3-9863 → 12-5-9863。
     * 只在三段式、第一段相同、去掉横杠后只差一个字符时认成同一个码，
     * 同一行的另一个真正不同的码（5-2-4679）第一段就不同，不会被误跳。</p>
     */
    private static boolean nearVariant(String a, String b) {
        if (a == null || b == null || a.indexOf('-') < 0 || b.indexOf('-') < 0) {
            return false;
        }
        int ia = a.indexOf('-');
        int ib = b.indexOf('-');
        if (!a.substring(0, ia).equalsIgnoreCase(b.substring(0, ib))) {
            return false;
        }
        String na = a.replace("-", "").replace(" ", "").toLowerCase();
        String nb = b.replace("-", "").replace(" ", "").toLowerCase();
        int la = na.length();
        int lb = nb.length();
        if (Math.abs(la - lb) > 1) {
            return false;
        }
        if (la == lb) {
            int diff = 0;
            for (int i = 0; i < la; i++) {
                if (na.charAt(i) != nb.charAt(i) && ++diff > 1) {
                    return false;
                }
            }
            return true;
        }
        String longer = la > lb ? na : nb;
        String shorter = la > lb ? nb : na;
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

    /** 候选行里出现这些词，才允许收 3 位短码 */
    private static final java.util.regex.Pattern PICKUP_WORD =
            java.util.regex.Pattern.compile("取件码|取货码|取餐码|提货码|自提码|开柜码|提柜码|取件");

    /** 运营商/客服类短信的上下文：这一行没有「取件」字样时，里面的数字不是取件码 */
    private static final java.util.regex.Pattern SERVICE_WORD =
            java.util.regex.Pattern.compile("拨打|致电|客服|热线|登录|中国移动|中国联通|中国电信"
                    + "|流量|话费|套餐|积分|订购|生效|到期|变更|取消");

    /**
     * OCR 结果能不能当取件码。
     *
     * <p>「350」这种三位裸数字是最典型的误报：状态栏的网速、距离、优惠金额
     * 被纯数字模型硬读出来，形状上完全合法。三位数只有在这一行明确写着
     * 「取件码 / 取餐码」时才收；带横杠的三段码和四位以上数字不受影响。</p>
     */
    /** 自己界面上的提示语（扫屏时的 toast），不能当作「这一行有取件码」的证据 */
    private static final java.util.regex.Pattern SELF_UI = java.util.regex.Pattern.compile(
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

    /**
     * 整屏（已剔除自家提示语）有没有出现「取件码」这类字样。
     *
     * <p>不带横杠的四位以上裸数字，形状和发送号码、订单号完全一样，
     * 只有屏幕上确实写着取件类字样时才收——否则状态栏那一行
     * 「130360 海南海南」会被当成取件码。</p>
     */
    private static boolean screenHasPickupWord(CharSequence transcript) {
        if (transcript == null || transcript.length() == 0) {
            return false;
        }
        return PICKUP_WORD.matcher(stripSelfUi(transcript.toString())).find();
    }

    private static boolean ocrCodeOk(String code, String line) {
        return ocrCodeOk(code, line, true);
    }

    private static boolean ocrCodeOk(String code, String line, boolean screenPickup) {
        if (code == null || code.length() == 0) {
            return false;
        }
        String lineClean = stripSelfUi(line);
        boolean labelled = lineClean != null && PICKUP_WORD.matcher(lineClean).find();
        // 打码手机号「138****8000」被 OCR 丢掉星号后只剩 7 位「1 开头」的数字，
        // 形状和取件码完全一样（实测会多存一条 1368000 / 1381234）。
        // 本行没有「取件码」标签就不收；带标签的仍当正常码处理。
        // 只在有行上下文时判：AI 只回一个裸码，拿不到行，别误伤它。
        if (line != null && !labelled && looksLikePhoneHead7(code)) {
            return false;
        }
        // 10086 / 10010 / 955xx / 400 这些客服号码，以及「请拨打 10086、登录 APP」
        // 这类运营商短信里的数字，形状和五位取件码一样，不能收。
        if (!labelled && looksLikeServiceNumber(code, line)) {
            return false;
        }
        // 状态栏的「14:00」被 OCR 丢掉冒号后就是「1400」，四位、纯数字、形状完全合法。
        // 四位里凡是能读成 HHMM 的，一律要本行写着「取件码」才收。
        if (looksLikeCompactClock(code) && !labelled) {
            return false;
        }
        if (code.indexOf('-') >= 0) {
            return true;
        }
        if (code.length() >= 4) {
            // 不带横杠的码：至少要有 4 位数字。状态栏的「A060」「5G 87」
            // 这种字母+两三位数字的形状会被 Tesseract 当成码，置信度只有 40 上下。
            int digits = 0;
            for (int i = 0; i < code.length(); i++) {
                if (code.charAt(i) >= '0' && code.charAt(i) <= '9') {
                    digits++;
                }
            }
            if (digits >= 4) {
                // 纯数字码必须本行或整屏有取件类字样，否则就是状态栏号码/订单号
                return labelled || screenPickup;
            }
        }
        return labelled;
    }

    /**
     * 给 AI 识别结果做同一套形状过滤。
     *
     * <p>云端模型偶尔会把状态栏的 350、时间 14:00 也列进取件码。这里复用本地
     * 那条规则：三位裸数字、能读成 HHMM 的四位数字、字母 + 两三位数字都不收。</p>
     */
    public static boolean aiCodeOk(String code) {
        return ocrCodeOk(code, null);
    }

    /** 客服热线 / 运营商短信里的号码 */
    private static boolean looksLikeServiceNumber(String code, String line) {
        if (code == null) {
            return false;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        String digits = sb.toString();
        if (digits.equals("10086") || digits.equals("10010") || digits.equals("10000")) {
            return true;
        }
        // 955xx（银行/保险客服）、400/800 开头的十位热线
        if (digits.length() == 5 && digits.startsWith("955")) {
            return true;
        }
        if ((digits.length() == 10 || digits.length() == 11)
                && (digits.startsWith("400") || digits.startsWith("800"))) {
            return true;
        }
        return line != null && SERVICE_WORD.matcher(line).find();
    }

    /** 1400 / 0915 这种去掉冒号的时间 */
    private static boolean looksLikeCompactClock(String code) {
        if (code == null || code.length() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            if (code.charAt(i) < '0' || code.charAt(i) > '9') {
                return false;
            }
        }
        int hour = (code.charAt(0) - '0') * 10 + (code.charAt(1) - '0');
        int minute = (code.charAt(2) - '0') * 10 + (code.charAt(3) - '0');
        return hour <= 23 && minute <= 59;
    }

    /**
     * 1368000 这种：7 位纯数字、13~19 开头。
     *
     * <p>手机号「138****8000」被 OCR 丢掉 4 个星号后正好剩 7 位，
     * 和取件码形状一样；真实取件码很少长这样，没标签就不收。</p>
     */
    private static boolean looksLikePhoneHead7(String code) {
        if (code == null || code.length() != 7) {
            return false;
        }
        for (int i = 0; i < 7; i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return code.charAt(0) == '1'
                && code.charAt(1) >= '3' && code.charAt(1) <= '9';
    }

    /**
     * 精读一个候选行：先用<b>完整语言模型</b>读，读不出码再退到数字表决。
     *
     * <p>顺序很重要。拼多多那行是「取件码 11-10-2037」，如果一上来就把白名单限成
     * 「0123456789-」，模型没有「取」这个选项，就只能硬凑一个数字出来，
     * 于是「取件码」三个字被读成 <code>885</code> 之类，拼在码前面变成假码。
     * 先放开认中文，标签老老实实读成汉字，横杠码就能被 extractScreenAll 按
     * 「标签 + 窗口内找码」的规则正确取出来。</p>
     *
     * <p>只有当裁切条里一个汉字都没有（拼多多某些页把码单独放大排版、
     * 淘宝的「复制」旁边只有 583716）时，才走数字表决——那种情况下白名单
     * 是加分项，不是干扰。</p>
     */
    private static final class Read {
        final String code;
        /** PP-OCR 读出来的：比 Tesseract 的粗扫行可信，不要再被 bandCode 覆盖 */
        final boolean ppOcr;
        /** 精读时读到的整行文字，用来补粗扫读花的标签 */
        final String raw;

        Read(String code, boolean ppOcr) {
            this(code, ppOcr, null);
        }

        Read(String code, boolean ppOcr, String raw) {
            this.code = code;
            this.ppOcr = ppOcr;
            this.raw = raw;
        }
    }

    private static Read readCandidate(Context context, TessBaseAPI api, Bitmap src,
                                      android.graphics.Rect band) {
        Bitmap crop = null;
        try {
            int padY = Math.max(6, band.height() / 4);
            // 水平余量单独放大：粗扫（0.5 倍图）偶尔丢尾字符，候选框右缘就停在
            // 最后一个「被读到」的字上，按字符宽（≈行高一半）再留出两个字的余量，
            // 精读裁原图时才能把丢掉的字捡回来。实测「取件码 9-9-4471」粗扫读成
            // 「件码 9-9-447」，框外那个 1 靠这里的余量才进得了精读图。
            int padX = Math.max(padY, Math.round(band.height() * 0.9f));
            int left = Math.max(0, band.left - padX);
            int top = Math.max(0, band.top - padY);
            int right = Math.min(src.getWidth(), band.right + padX);
            int bottom = Math.min(src.getHeight(), band.bottom + padY);
            if (right - left < 12 || bottom - top < 8) {
                return null;
            }
            crop = Bitmap.createBitmap(src, left, top, right - left, bottom - top);

            // ⓪ 先用 PP-OCR 的识别头读这一行。Tesseract 找行/定位很稳，但中文界面的
            // 小字数字经常 9→7、把行尾的字粘进码里；同一批截图 PP-OCR 的识别头
            // 对 84-1-9252、034298、12-3-9863 都是 0.99 以上。读出了合法码就直接定稿。
            PpOcrRec.Result pp = PpOcrRec.read(context, crop);
            if (pp != null && pp.conf >= 0.55f) {
                java.util.List<String> ppCodes = CodeExtractor.extractScreenAll(pp.text);
                String ppPick = ppCodes.isEmpty() ? null : ppCodes.get(0);
                if (ppPick == null) {
                    ppPick = CodeExtractor.codeFromBand(pp.text);
                }
                if (ppPick == null) {
                    // PP-OCR 会把码旁边的快递 logo 一起读进来：「ZD84-1-9252」
                    // （ZTO 的 ZD）、「中通12-4-6011」。整行抽码的边界规则不认
                    // 前面粘着字母的码，这里直接在三段式形状上兜一次。
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("(\\d{1,3}-\\d{1,2}-\\d{1,5})").matcher(pp.text);
                    if (m.find()) {
                        ppPick = m.group(1);
                    }
                }
                android.util.Log.i("FastCodeScreen", "ppocr chars=" + pp.text.length()
                        + " conf=" + Math.round(pp.conf * 100)
                        + " code=" + (ppPick == null ? "none" : "hit"));
                if (ppPick != null && ocrCodeOk(ppPick, pp.text)) {
                    return new Read(ppPick, true, pp.text);
                }
            }

            // ① 完整模型读一遍（含中文），交给整屏抽码规则
            String text = readFull(api, crop);
            if (text != null && text.length() > 0) {
                java.util.List<String> codes = CodeExtractor.extractScreenAll(text);
                String picked = codes.isEmpty() ? null : codes.get(0);
                if (picked == null) {
                    picked = CodeExtractor.codeFromBand(text);
                }
                // 高置信度快速通道：完整模型把这一行读得很清楚（平均置信度 >= 92）
                // 就直接定稿，不再切下划线重读、也不再跑三路数字表决。
                // 那两遍每个候选要 0.3~0.8 秒，一屏十个候选能省好几秒；
                // 它们本来只是为了救 3/5、8/6 这种「置信度低、字糊」的读数，
                // 读得清清楚楚时再跑纯属重复劳动。
                // 诊断：精读到底读出了什么、置信度多少（排查丢字/误读时对着看）
                android.util.Log.i("FastCodeScreen", "refine crop=" + crop.getWidth() + "x"
                        + crop.getHeight() + " text=[" + text + "] picked=" + picked
                        + " conf=" + lastConfidence);
                if (picked != null && lastConfidence >= 92) {
                    android.util.Log.i("FastCodeScreen", "fast path conf="
                            + lastConfidence + " [" + picked + "]");
                    return new Read(picked, false, text);
                }
                if (picked != null && !hasHan(text)) {
                    // 先试「切掉下划线再读一遍」：码底下那条横线会把 3/5 的下半圈糊住，
                    // 两遍都读出码且形状一致时，谁的置信度高就信谁。
                    Bitmap trimmed = trimUnderline(crop);
                    if (trimmed != null) {
                        int conf1 = lastConfidence;
                        String text2 = readFull(api, trimmed);
                        int conf2 = lastConfidence;
                        trimmed.recycle();
                        String alt = text2 == null ? null
                                : CodeExtractor.codeFromBand(text2);
                        android.util.Log.i("FastCodeScreen", "underline conf " + conf1
                                + " -> " + conf2 + ", [" + picked + "] vs [" + alt + "]");
                        if (alt != null && sameShape(alt, picked) && conf2 > conf1) {
                            picked = alt;
                        }
                    }
                    // 这一段里没有汉字，说明裁到的就是码本身：再走一遍数字三路表决。
                    // 完整模型认形近字（3/5、8/6、0/6）不如纯数字模型稳，
                    // 表决结果形状一致时就以表决为准——错一位这个码就取不出来。
                    String vote = readBandConsensus(api, src, band);
                    android.util.Log.i("FastCodeScreen", "vote full=[" + picked
                            + "] consensus=[" + vote + "]");
                    if (vote != null && sameShape(vote, picked)) {
                        return new Read(vote, false, text);
                    }
                }
                if (picked != null) {
                    return new Read(picked, false, text);
                }
                // ② 这段里还有汉字，说明标签就在旁边只是没配成对——别再用数字表决糟蹋它
                if (hasHan(text)) {
                    return null;
                }
            }

            // ③ 纯数字/字母的窄条：这时候白名单反而提高准确率。
            // 但整条里既没标签也没形状时，数字模型会把「350」这类文案数字
            // 硬读成一个码，所以返回值同样要过 ocrCodeOk（单看形状）。
            String voteOnly = readBandConsensus(api, src, band);
            return ocrCodeOk(voteOnly, null) ? new Read(voteOnly, false) : null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (crop != null && crop != src) {
                // 同上：裁切区域正好覆盖整张图时 createBitmap 返回的是源图，
                // 回收它会把调用方的位图弄废
                crop.recycle();
            }
        }
    }

    /** 用完整语言模型（chi_sim+eng）读一张小图 */
    private static String readFull(TessBaseAPI api, Bitmap crop) {
        Bitmap big = null;
        try {
            // 放大倍数按行高自适应：tesseract 的舒适字高约 30~50px。
            // 固定 3 倍在大字场景（柜机屏 110px 高的码）会放到 330px，
            // 笔画粗到 tess 内部分割失败——实测整行丢尾字符就是这么来的。
            // 小字（截图里 12~16px 的码行）仍按比例放大到 ~48px。
            float k = Math.max(1.0f, Math.min(3.0f, 48f / crop.getHeight()));
            int maxW = 2400;
            if (crop.getWidth() * k > maxW) {
                k = maxW / (float) crop.getWidth();
            }
            big = k > 1.0f
                    ? Bitmap.createScaledBitmap(crop,
                    Math.max(1, Math.round(crop.getWidth() * k)),
                    Math.max(1, Math.round(crop.getHeight() * k)), true)
                    : crop;
            // 分页模式要看裁切的形状：短信里那条「请凭 577700 至中通圆通七号柜…」
            // 会折成四五行，用 PSM_SINGLE_LINE 只会读到第一行，码就丢了。
            // 又扁又长的（拼多多的「取件码 11-10-2037」那一行、宽高比 > 6）
            // 才是真正的单行，那时 SINGLE_LINE 更干净。
            float ratio = crop.getHeight() <= 0 ? 1f : crop.getWidth() / (float) crop.getHeight();
            api.setPageSegMode(ratio > 6f
                    ? PSM_SINGLE_LINE
                    : TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK);
            api.setVariable("tessedit_char_whitelist", "");
            api.setImage(big);
            String text = api.getUTF8Text();
            // 顺手记下这一遍的平均置信度：下面「切掉下划线再读一遍」要靠它决定信谁
            lastConfidence = api.meanConfidence();
            return text == null ? "" : text.trim();
        } catch (Throwable t) {
            lastConfidence = -1;
            return null;
        } finally {
            if (big != null && big != crop) {
                big.recycle();
            }
        }
    }

    /**
     * 把码底下那条下划线切掉。
     *
     * <p>为什么要切：微信、短信、电商 App 经常给取件码加一条下划线或底色条，
     * 它就贴在字底上，把 3、5 这种靠下半圈开口方向区分的字形连成一整块。
     * 实测 t3 那张图里真值 34-1-1254，不切读出 54-1-1254，切掉后 3 的开口恢复，
     * 两条路径都能读对。</p>
     *
     * <p>只在底边附近找「几乎占满整行」的深色横条，人眼看上去就是一条线；
     * 字的笔画不可能占满整行宽度，所以不会误切。</p>
     *
     * @return 切好的新图；没找到横条（或本来就切不了）时返回 null
     */
    private static Bitmap trimUnderline(Bitmap crop) {
        try {
            int w = crop.getWidth();
            int h = crop.getHeight();
            if (w < 16 || h < 12) {
                return null;
            }
            int[] row = new int[w];
            int lineTop = -1;
            // 从最底一行往上找「几乎整行都有墨」的那几行
            for (int y = h - 1; y >= Math.max(0, h * 3 / 4); y--) {
                crop.getPixels(row, 0, w, 0, y, w, 1);
                int ink = 0;
                for (int x = 0; x < w; x++) {
                    int c = row[x];
                    int a = (c >>> 24) & 0xFF;
                    if (a < 40) {
                        continue;
                    }
                    int lum = (((c >> 16) & 0xFF) * 30
                            + ((c >> 8) & 0xFF) * 59
                            + (c & 0xFF) * 11) / 100;
                    if (lum < 200) {
                        ink++;
                    }
                }
                if (ink * 100 < w * 70) {
                    // 这一行不是横条；横条只可能连续出现在最底部，断开就停
                    if (lineTop > 0) {
                        break;
                    }
                    continue;
                }
                lineTop = y;
            }
            if (lineTop <= 4 || lineTop >= h - 1) {
                return null;
            }
            int newH = lineTop - 2;
            if (newH < 8) {
                return null;
            }
            return Bitmap.createBitmap(crop, 0, 0, w, newH);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 两个读数是不是同一个码的两种读法：长度、横杠位置都一样，只有字符可能差。
     * 只有这种时候才敢用表决结果替换完整模型的读数——否则可能是读出了别的东西。
     */
    private static boolean sameShape(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        for (int i = 0; i < a.length(); i++) {
            if ((a.charAt(i) == '-') != (b.charAt(i) == '-')) {
                return false;
            }
        }
        return true;
    }

    /** 这段文字里有没有汉字 */
    private static boolean hasHan(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x4E00 && s.charAt(i) <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }
    /** 这一行值得单独精读吗：带标签，或者整行本身就是个码 */
    /** 20261127 这种八位日期不当取件码 */
    private static boolean looksLikeDate8(String v) {
        if (v == null || v.length() != 8) {
            return false;
        }
        try {
            int year = Integer.parseInt(v.substring(0, 4));
            int month = Integer.parseInt(v.substring(4, 6));
            int day = Integer.parseInt(v.substring(6, 8));
            return year >= 1990 && year <= 2099
                    && month >= 1 && month <= 12 && day >= 1 && day <= 31;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean looksLikeCodeLine(String line) {
        String s = line.trim();
        if (s.length() < 3 || s.length() > 60) {
            return false;
        }
        if (LABEL_HINT.matcher(s).find()) {
            return true;
        }
        // 整行就是个日期：三段横杠但那是年月日，精读它纯属浪费
        if (DATE_LINE.matcher(s).matches()) {
            return false;
        }
        // 字母开头的多段码（得物「Y-11-4」）：形状规则接不住，单独放行
        if (LETTER_DASH_IN_LINE.matcher(s).find()) {
            return true;
        }
        if (LINE_IS_CODE.matcher(s).matches()) {
            // 纯数字/字母行：至少 4 位数字才算候选。
            // 状态栏电量「100」刚好 3 位，以前会被当成取件码存进列表；
            // 真实取件码最少也是 0951 / 583716 这种 4 位起。
            // 不足 4 位别一棍子打死，往下还要让 CODE_IN_LINE 判断带横杠的短码。
            int digits = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= '0' && c <= '9') {
                    digits++;
                }
            }
            if (digits >= 4) {
                return true;
            }
        }
        // 行里单独一段 5~8 位数字：菜鸟待取页 034298 这种，行尾还挂着图标/汉字。
        // 纯日期（20261127）和手机号/运单号（9 位以上）都不算。
        java.util.regex.Matcher bare = BARE_IN_LINE.matcher(s);
        while (bare.find()) {
            if (!looksLikeDate8(bare.group(1))) {
                return true;
            }
        }
        // 行内夹着码（左右被垃圾字母包着）：三段式的直接算候选；
        // 两段式的要有 4 位以上数字，免得「11-14」这种日期把整行拉进来。
        java.util.regex.Matcher m = CODE_IN_LINE.matcher(s);
        while (m.find()) {
            String shape = m.group();
            if (countChar(shape, '-') >= 2) {
                return true;
            }
            int digits = 0;
            for (int i = 0; i < shape.length(); i++) {
                char c = shape.charAt(i);
                if (c >= '0' && c <= '9') {
                    digits++;
                }
            }
            if (digits >= 4) {
                return true;
            }
        }
        // 行里没有任何汉字标签，但夹着一个字母数字混排的码（M12 / A8K2 / M707）。
        // 很多 App 把「取餐号」做成图标，文字层里只剩码本身——这类屏原来一个都挑不出来。
        if (!hasHan(s)) {
            java.util.regex.Matcher alnum = CODE_ALNUM.matcher(s);
            while (alnum.find()) {
                String shape = alnum.group();
                if (hasDigit(shape) && hasLetter(shape)) {
                    return true;
                }
            }
            // 纯数字：只在整行很短（基本就一个号）时才当真，
            // 否则「今天天气 25 度」这种也会被当成候选
            if (s.length() <= 12 && CODE_PLAIN.matcher(s).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return true;
            }
        }
        return false;
    }

    private static int countChar(String s, char target) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == target) {
                n++;
            }
        }
        return n;
    }

    /**
     * 同一条码读三遍，按字符表决。
     *
     * <p>为什么要这么干：3 和 5 在 40px 字高、微信二次压缩之后本来就只有两三个像素的差别，
     * 任何单一预处理都会在某张图上翻车（实测同一张图：原图读出 7982、红通道读出 7989、
     * 放大四倍读出 79898）。与其赌一种预处理，不如三种各读一遍，逐位投票——三种里有两种
     * 认成 9 的那一位就是 9，剩下一位谁对谁错都不影响结论。</p>
     *
     * <p>三路分别是：① 原色×3（保留蓝色链接字的颜色对比）；② 红通道二值×3（蓝色字在红通道
     * 里接近纯黑，最干净）；③ 灰度二值×4（放大最多，适合小字）。</p>
     */
    private static String readBandConsensus(TessBaseAPI api, Bitmap src, android.graphics.Rect band) {
        Bitmap crop = null;
        java.util.List<String> votes = new java.util.ArrayList<String>();
        try {
            int pad = Math.max(4, band.height() / 6);
            int left = Math.max(0, band.left - pad);
            int top = Math.max(0, band.top - pad);
            int right = Math.min(src.getWidth(), band.right + pad);
            int bottom = Math.min(src.getHeight(), band.bottom + pad);
            if (right - left < 12 || bottom - top < 8) {
                return null;
            }
            crop = Bitmap.createBitmap(src, left, top, right - left, bottom - top);

            String a = ocrDigits(api, scaleTo(crop, 3.0f));
            if (a != null) {
                votes.add(a);
            }
            Bitmap red = redChannel(crop);
            String b = red == null ? null : ocrDigits(api, scaleTo(red, 3.0f));
            if (red != null) {
                red.recycle();
            }
            // 两路一致就直接定稿，省掉第三路（灰度二值那一遍实测只添乱、还要 200ms）
            if (a != null && a.equals(b)) {
                return a;
            }
            if (b != null) {
                votes.add(b);
            }
            Bitmap mono = grayBinary(crop, 150);
            String c = mono == null ? null : ocrDigits(api, scaleTo(mono, 4.0f));
            if (mono != null) {
                mono.recycle();
            }
            votes.add(c);

            return voteChars(votes);
        } catch (Throwable t) {
            return null;
        } finally {
            if (crop != null && crop != src) {
                // 同上：裁切区域正好覆盖整张图时 createBitmap 返回的是源图，
                // 回收它会把调用方的位图弄废
                crop.recycle();
            }
        }
    }

    /** 把一张小图按倍数放大（宽度封顶，避免爆内存） */
    private static Bitmap scaleTo(Bitmap src, float k) {
        int maxW = 2400;
        if (src.getWidth() * k > maxW) {
            k = maxW / (float) src.getWidth();
        }
        if (k <= 1.0f) {
            // 返回副本而不是 src 本身：ocrDigits 会回收传入的图，
            // 直接交出 src 会让调用方后面还要用的原图被提前回收。
            return src.copy(src.getConfig() != null ? src.getConfig()
                    : Bitmap.Config.ARGB_8888, false);
        }
        // 不回收 src：readBandConsensus 要用同一张 crop 连跑原色、红通道、灰度二值三路。
        // 早先这里 recycle(src) 让后两路拿到废图，三路表决退化成单路，形近码纠正失效。
        // 放大出来的是新图，由 ocrDigits 负责回收；src 由调用方 finally 统一回收。
        return Bitmap.createScaledBitmap(src,
                Math.max(1, Math.round(src.getWidth() * k)),
                Math.max(1, Math.round(src.getHeight() * k)), true);
    }

    /** 灰度 + 固定阈值二值化，返回黑白图（调用方负责回收） */
    private static Bitmap grayBinary(Bitmap src, int threshold) {
        try {
            Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
            int w = out.getWidth();
            int h = out.getHeight();
            int[] px = new int[w * h];
            out.getPixels(px, 0, w, 0, 0, w, h);
            for (int i = 0; i < px.length; i++) {
                int v = px[i];
                int gray = (((v >> 16) & 0xFF) * 30 + ((v >> 8) & 0xFF) * 59 + (v & 0xFF) * 11) / 100;
                px[i] = gray < threshold ? 0xFF000000 : 0xFFFFFFFF;
            }
            out.setPixels(px, 0, w, 0, 0, w, h);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 单行、只认数字和横杠地读一张图，返回第一个码形状 */
    private static String ocrDigits(TessBaseAPI api, Bitmap img) {
        try {
            api.setPageSegMode(PSM_SINGLE_LINE);
            api.setVariable("tessedit_char_whitelist", "0123456789-");
            api.setVariable("classify_bln_numeric_mode", "1");
            api.setImage(img);
            String text = api.getUTF8Text();
            api.setVariable("tessedit_char_whitelist", "");
            api.setVariable("classify_bln_numeric_mode", "0");
            if (img != null) {
                img.recycle();
            }
            if (text == null) {
                return null;
            }
            // 先按「整屏规则」认（带标签、带横杠的最可信）
            java.util.List<String> cs = CodeExtractor.extractAll(text);
            if (!cs.isEmpty()) {
                return cs.get(0);
            }
            // 再按「这一条已经是码了」认：拼多多的纯数字码裁出来只有 583716 六个字，
            // 旁边没有「取件码」标签，走上面那条一定认不出来。
            return CodeExtractor.codeFromBand(text);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 三路结果表决：先看有没有两路完全相同；没有就逐位投票。
     * 逐位投票只在三路长度一致时进行（长度不一致说明有人多认了一位，交给上层规则处理）。
     */
    private static String voteChars(java.util.List<String> votes) {
        java.util.List<String> ok = new java.util.ArrayList<String>();
        for (String s : votes) {
            if (s != null && s.length() > 0) {
                ok.add(s);
            }
        }
        if (ok.isEmpty()) {
            return null;
        }
        if (ok.size() == 1) {
            return ok.get(0);
        }
        // ① 两路以上完全一致 → 直接采用
        for (int i = 0; i < ok.size(); i++) {
            int same = 0;
            for (int j = 0; j < ok.size(); j++) {
                if (ok.get(i).equals(ok.get(j))) {
                    same++;
                }
            }
            if (same >= 2) {
                return ok.get(i);
            }
        }
        // ② 逐位多数表决（长度一致才有意义）
        int len = ok.get(0).length();
        boolean sameLen = true;
        for (String s : ok) {
            if (s.length() != len) {
                sameLen = false;
                break;
            }
        }
        if (!sameLen) {
            return ok.get(0);
        }
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char best = ok.get(0).charAt(i);
            int bestCount = 0;
            for (int x = 0; x < ok.size(); x++) {
                char c = ok.get(x).charAt(i);
                int cnt = 0;
                for (int y = 0; y < ok.size(); y++) {
                    if (ok.get(y).charAt(i) == c) {
                        cnt++;
                    }
                }
                if (cnt > bestCount) {
                    bestCount = cnt;
                    best = c;
                }
            }
            sb.append(best);
        }
        return sb.toString();
    }

    /**
     * 只把「数字那一小段」再读一遍：行裁切图里先按词框把中文标签涂白，只留数字和横杠，
     * 再用数字白名单单行识别。
     *
     * <p>为什么要涂白：整行带「取货码」三个汉字时开白名单，Tesseract 会硬把汉字映射成
     * 数字（读出 885-6-7989）；把汉字区域抹掉之后白名单只剩数字可选，3/5/8 这类形近字
     * 的误判明显下降。</p>
     */
    private static String readBandDigits(TessBaseAPI api, Bitmap src, android.graphics.Rect band,
                                         java.util.List<WordBox> words) {
        try {
            int pad = Math.max(4, band.height() / 6);
            int left = Math.max(0, band.left - pad);
            int top = Math.max(0, band.top - pad);
            int right = Math.min(src.getWidth(), band.right + pad);
            int bottom = Math.min(src.getHeight(), band.bottom + pad);
            if (right - left < 12 || bottom - top < 8) {
                return null;
            }
            Bitmap crop = Bitmap.createBitmap(src, left, top, right - left, bottom - top)
                    .copy(android.graphics.Bitmap.Config.ARGB_8888, true);
            android.graphics.Canvas canvas = new android.graphics.Canvas(crop);
            android.graphics.Paint pen = new android.graphics.Paint();
            pen.setColor(android.graphics.Color.WHITE);
            pen.setStyle(android.graphics.Paint.Style.FILL);
            for (WordBox w : words) {
                if (w.rect.bottom <= band.top || w.rect.top >= band.bottom) {
                    continue;
                }
                if (hasDigit(w.text)) {
                    continue;
                }
                // 汉字/标点所在的地方涂白，白名单就没机会把它们认成数字
                canvas.drawRect(w.rect.left - left - 2, w.rect.top - top - 2,
                        w.rect.right - left + 2, w.rect.bottom - top + 2, pen);
            }

            float k = 3.0f;
            int maxW = 2400;
            if (right - left > 0 && (right - left) * k > maxW) {
                k = maxW / (float) (right - left);
            }
            Bitmap big = k > 1.0f
                    ? Bitmap.createScaledBitmap(crop,
                    Math.round(crop.getWidth() * k), Math.round(crop.getHeight() * k), true)
                    : crop;
            api.setPageSegMode(PSM_SINGLE_LINE);
            api.setVariable("tessedit_char_whitelist", "0123456789-");
            api.setImage(big);
            String text = api.getUTF8Text();
            api.setVariable("tessedit_char_whitelist", "");
            if (big != crop) {
                big.recycle();
            }
            if (crop != src) {
                // createBitmap 可能直接返回源图，回收它会把调用方的位图弄废
                crop.recycle();
            }
            if (text == null) {
                return null;
            }
            // 这条也是「整行已经确定是码」的窄条，同样允许纯数字
            java.util.List<String> cs = CodeExtractor.extractAll(text);
            return cs.isEmpty() ? CodeExtractor.codeFromBand(text) : cs.get(0);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 词框：第一遍读整页时顺手记下来，第二遍用来涂白非数字区域 */
    static final class WordBox {
        final String text;
        final android.graphics.Rect rect;

        WordBox(String text, android.graphics.Rect rect) {
            this.text = text;
            this.rect = rect;
        }
    }

    /** Tesseract 的分页模式：整块文本（对付宽扁的裁切图比自动分页可靠） */
    public static final int PSM_SINGLE_BLOCK = 6;

    /** 单行文本 */
    public static final int PSM_SINGLE_LINE = 7;

    /**
     * 给「宽扁裁切图」准备的第二版图：灰度 → 二值 → 放大 1.5 倍。
     *
     * <p>实测：同一条 1200×497 的妈妈驿站短信裁切图，原图走自动分页会把气泡首行
     * （含取件码）整行漏掉，二值+放大后改用整块分页就能读全。</p>
     */
    public static Bitmap prepareForBlock(Bitmap src) {
        if (src == null) {
            return null;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int[] pixels = new int[w * h];
            src.getPixels(pixels, 0, w, 0, 0, w, h);
            for (int i = 0; i < pixels.length; i++) {
                int c = pixels[i];
                int gray = (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
                int v = gray < 150 ? 0x000000 : 0xFFFFFF;
                pixels[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
            Bitmap mono = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mono.setPixels(pixels, 0, w, 0, 0, w, h);
            // 长边别超过 3000，纯为省内存；裁切图一般远小于这个值
            float k = 1.5f;
            int longSide = Math.max(w, h);
            if (longSide * k > 3000) {
                k = 3000f / longSide;
            }
            if (k <= 1.0f) {
                return mono;
            }
            Bitmap big = Bitmap.createScaledBitmap(mono, Math.round(w * k), Math.round(h * k), true);
            if (big != mono) {
                mono.recycle();
            }
            return big;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 反相二值：给「深色气泡上的白字」用。
     *
     * <p>支付宝、部分银行的短信助手、暗色模式的聊天界面，消息是彩色/深色底配白字，
     * 直接二值得到的是「黑底白字」，Tesseract 只认「白底黑字」，整块会读不出来。
     * 先把亮度翻过来（255 - gray）再二值，极性就对了。</p>
     */
    public static Bitmap invertBinary(Bitmap src) {
        if (src == null) {
            return null;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int[] pixels = new int[w * h];
            src.getPixels(pixels, 0, w, 0, 0, w, h);
            for (int i = 0; i < pixels.length; i++) {
                int c = pixels[i];
                int gray = (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
                int v = (255 - gray) < 150 ? 0x000000 : 0xFFFFFF;
                pixels[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
            Bitmap mono = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mono.setPixels(pixels, 0, w, 0, 0, w, h);
            float k = 1.5f;
            int longSide = Math.max(w, h);
            if (longSide * k > 3000) {
                k = 3000f / longSide;
            }
            if (k <= 1.0f) {
                return mono;
            }
            Bitmap big = Bitmap.createScaledBitmap(mono, Math.round(w * k), Math.round(h * k), true);
            if (big != mono) {
                mono.recycle();
            }
            return big;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 按「红通道」出灰度图。
     *
     * <p>微信里取件码是蓝色的（#1A73E8 一类），按亮度算灰度只有 ~101，和黑字一样灰；
     * 但蓝字的红分量只有 ~26，拿红通道当灰度，蓝字立刻变成近黑、白底依旧全白，
     * 对比度比亮度法高一截，数字更不容易认错。</p>
     */
    /**
     * 先缩到长边 {@code maxSide} 再按红分量二值。
     *
     * <p>同样一张 1080×2400 的截图，直接对原图逐像素二值再交给 Tesseract，
     * 比先缩放（硬件加速）再二值慢一倍多——像素量少一半，Tesseract 的
     * 布局分析也只在缩小后的图上跑。字高 38px 的正文缩到 1600 长边后
     * 仍有 25px，远高于 Tesseract 的可用下限。</p>
     */
    public static Bitmap redChannelScaled(Bitmap src, int maxSide) {
        return redChannelScaled(src, maxSide, false);
    }

    /**
     * 同上，可指定极性。
     *
     * <p>{@code invert=true} 用于「浅字压深底」（深色气泡、蓝底白字的短信）：
     * 红分量把气泡压成纯黑、字仍是纯白，反相后才是 Tesseract 认的黑字白底。
     * 不反相的话这两类图第一路必然空跑一趟。</p>
     */
    public static Bitmap redChannelScaled(Bitmap src, int maxSide, boolean invert) {
        if (src == null) {
            return null;
        }
        Bitmap base = fit(src, maxSide);
        return redChannel(base, invert);
    }

    /** 采样估个平均亮度（0–255）：用来决定红通道该不该反相，抽样 1/16 像素，几毫秒 */
    public static int meanLuma(Bitmap src) {
        if (src == null) {
            return 255;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int step = Math.max(1, Math.min(w, h) / 64);
            long sum = 0;
            long n = 0;
            for (int y = 0; y < h; y += step * 4) {
                for (int x = 0; x < w; x += step * 4) {
                    int p = src.getPixel(x, y);
                    int r = (p >> 16) & 0xFF;
                    int g = (p >> 8) & 0xFF;
                    int b = p & 0xFF;
                    sum += (r * 299 + g * 587 + b * 114) / 1000;
                    n++;
                }
            }
            return n == 0 ? 255 : (int) (sum / n);
        } catch (Throwable t) {
            return 255;
        }
    }

    public static Bitmap redChannel(Bitmap src) {
        return redChannel(src, false);
    }

    private static Bitmap redChannel(Bitmap src, boolean invert) {
        if (src == null) {
            return null;
        }
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int[] pixels = new int[w * h];
            src.getPixels(pixels, 0, w, 0, 0, w, h);
            for (int i = 0; i < pixels.length; i++) {
                int r = (pixels[i] >> 16) & 0xFF;
                // 红分量低于阈值算「底色」，高于算「字」；反相就是把这层关系倒过来
                int v = (r < 150) != invert ? 0x000000 : 0xFFFFFF;
                pixels[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
            Bitmap mono = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mono.setPixels(pixels, 0, w, 0, 0, w, h);
            return mono;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap fit(Bitmap src, int maxSide) {        if (maxSide <= 0) {
            return src;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.max(w, h);
        if (side <= maxSide) {
            return src;        }
        float k = maxSide / (float) side;
        return Bitmap.createScaledBitmap(src, Math.round(w * k), Math.round(h * k), true);
    }

    /** 后台线程识别，结果回主线程 */
    public static void recognizeAsync(final Context context, final Bitmap bitmap,
                                      final Callback callback) {
        recognizeAsync(context, bitmap, 0, false, 0, callback);
    }

    public static void recognizeAsync(final Context context, final Bitmap bitmap, final int maxSide,
                                      final boolean digitsOnly, final int psm,
                                      final Callback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String text = recognize(context, bitmap, maxSide, digitsOnly, psm);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (text.length() == 0) {
                            callback.onError("没读出文字");
                        } else {
                            callback.onText(text);
                        }
                    }
                });
            }
        }, "code-ocr").start();
    }

    /**
     * 提前把语言包和 Tesseract 引擎在后台初始化好。
     *
     * <p>引擎第一次 init 要把 6.5MB 的 traineddata 拷出来、再建本地模型，实测 1.5~3 秒。
     * 以前这段时间是算在「用户点一下」里的——点了要愣两三秒才开始出字。服务一起来
     * 就在低优先级线程里预热，等用户真点的时候引擎已经是热的了。</p>
     *
     * <p>{@code getEngine} 是 synchronized，预热线程和识别线程共用同一把锁，
     * 所以不会有两个引擎同时初始化；预热没做完就来识别时，识别会等它做完，
     * 结果和不预热完全一样，只是慢的那一截挪到了用户点之前。</p>
     */
    public static void warmUp(final Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                long start = android.os.SystemClock.uptimeMillis();
                try {
                    getEngine(app);
                    android.util.Log.i("FastCodeScreen", "ocr engine warmed in "
                            + (android.os.SystemClock.uptimeMillis() - start) + "ms");
                } catch (Throwable ignored) {
                    // 预热失败不用管，真正识别时还会再试一次
                }
                // PP-OCR 的模型更大：顺手把 10.8MB 拷出来、建好 session，
                // 第一次按「读这一屏」不用再等初始化。
                try {
                    PpOcrRec.warmUp(app);
                } catch (Throwable ignored) {
                    // 没打包模型/ABI 不匹配时 read 会回退 Tesseract
                }
            }
        }, "fastcode-ocr-warm");
        t.setDaemon(true);
        t.start();
    }


    private static synchronized TessBaseAPI getEngine(Context context) throws IOException {
        if (engine != null) {
            return engine;
        }
        File dir = dataDir(context);
        ensureAssets(context, dir);

        TessBaseAPI api = new TessBaseAPI();
        // 语言包放在 files/tessdata 下，所以 datapath 传 files 目录
        boolean ok = api.init(context.getFilesDir().getAbsolutePath(), "chi_sim+eng");
        // 提速三件套（init 后设一次即生效）：
        //   do_invert   —— 让 Tesseract 别再自己试一遍反相候选，深底白字的场景由
        //                  invertBinary 显式处理，不需要通用层每次多跑一轮；
        //   debug_file  —— 指到 /dev/null，不写调试图（部分 ROM 上写失败还要重试）；
        //   vertical_text —— 关掉竖排检测，取件码/短信里不会出现竖排文字。
        api.setVariable("tessedit_do_invert", "0");
        api.setVariable("debug_file", "/dev/null");
        api.setVariable("textord_tabfind_vertical_text", "0");
        if (!ok) {
            // 有些机型读 chi_sim+eng 组合会失败，退回单语言再试一次
            api.recycle();
            api = new TessBaseAPI();
            if (!api.init(context.getFilesDir().getAbsolutePath(), "eng")) {
                throw new IOException("tessdata init failed");
            }
        }
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
        engine = api;
        return engine;
    }

    private static File dataDir(Context context) {
        return new File(context.getFilesDir(), "tessdata");
    }

    /** 把 assets/tessdata 下的语言包拷到 files/tessdata，只拷一次 */
    private static void ensureAssets(Context context, File dir) throws IOException {
        String stamp = "v" + ASSET_VERSION;
        File marker = new File(dir, ".stamp");
        if (dir.isDirectory() && marker.exists() && stamp.equals(readSmall(marker))) {
            return;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        String[] names = {"chi_sim.traineddata", "eng.traineddata"};
        for (String name : names) {
            File out = new File(dir, name);
            if (out.exists() && out.length() > 0) {
                continue;
            }
            copyAsset(context, "tessdata/" + name, out);
        }
        writeSmall(marker, stamp);
    }

    private static void copyAsset(Context context, String assetPath, File out) throws IOException {
        InputStream in = context.getAssets().open(assetPath);
        OutputStream os = new FileOutputStream(out);
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
            os.flush();
        } finally {
            try {
                os.close();
            } catch (IOException ignored) {
            }
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String readSmall(File file) {
        try {
            InputStream in = new java.io.FileInputStream(file);
            byte[] buf = new byte[16];
            int n = in.read(buf);
            in.close();
            return n <= 0 ? "" : new String(buf, 0, n, "UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeSmall(File file, String text) {
        try {
            OutputStream os = new FileOutputStream(file);
            os.write(text.getBytes("UTF-8"));
            os.close();
        } catch (IOException ignored) {
        }
    }
}
