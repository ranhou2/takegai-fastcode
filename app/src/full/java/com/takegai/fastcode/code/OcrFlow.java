package com.takegai.fastcode.code;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.takegai.fastcode.R;
import com.takegai.fastcode.UiToast;

import java.io.InputStream;
import java.lang.ref.WeakReference;

/**
 * 「识别截图」的完整流程：选图 → 解码 → OCR → 交给 {@link CodesActions} 抽码存下。
 *
 * <p>Activity 里只要 {@code OcrFlow.pick(this)} 和
 * {@code OcrFlow.handleResult(this, requestCode, resultCode, data, onDone)} 两行。</p>
 */
public final class OcrFlow {

    /** 选图的 requestCode，Activity 里比对用 */
    public static final int REQUEST_PICK = 0x0C01;

    /**
     * 长边上限。手机截图常见 1080×2400 / 1200×2670，这个值保证原图直接进识别。
     *
     * <p>实测：同一张 1200×2670 的短信截图，缩到 1335 高时会把「23」认成「25」，
     * 还会凭空多出「27080」这种数字；换成原图就全对。Tesseract 对字高很敏感，
     * 宁可多花 100ms，也别先降分辨率。</p>
     */
    private static final int MAX_SIDE = 3200;

    /**
     * 红通道这一路的长边上限。红通道是主力（蓝色链接字隔离得最干净），
     * 但它原来吃的是原图全分辨率：1080×2400 光二值化就要几十毫秒，
     * Tesseract 再对 260 万像素做布局分析。缩到 1600 后字高仍有 25px 左右，
     * 实测三类截图识别结果与全分辨率完全一致，耗时却少一半。
     */
    private static final int RED_SIDE = 1600;

    /** 平均亮度低于这个值按「深色屏」处理（深色模式截图、深底气泡居多） */
    private static final int DARK_LUMA = 110;

    private OcrFlow() {
    }

    /** 打开系统图库选一张图（不申请权限，走 SAF） */
    public static void pick(Activity activity) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            activity.startActivityForResult(intent, REQUEST_PICK);
        } catch (Exception e) {
            UiToast.show(activity, R.string.ocr_no_picker);
        }
    }

    /** 识别结果：投票后的码 + 原始识别文本（原文要留着，快递公司/地址/单号都从它里面抽） */
    public static final class Result {
        public final java.util.List<String> codes;
        public final String text;

        Result(java.util.List<String> codes, String text) {
            this.codes = codes;
            this.text = text;
        }
    }

    /** 在 onActivityResult 里调；识别完把结果交给 callback（主线程） */
    public static void handleResult(final Activity activity, int requestCode, int resultCode,
                                    Intent data, final Runnable onDone) {
        if (requestCode != REQUEST_PICK || resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        Bitmap bitmap;
        try {
            bitmap = decode(activity, uri);
        } catch (Throwable t) {
            bitmap = null;
        }
        if (bitmap == null) {
            UiToast.show(activity, R.string.ocr_decode_failed);
            return;
        }

        UiToast.show(activity, R.string.ocr_working);
        final WeakReference<Activity> ref = new WeakReference<Activity>(activity);
        final Bitmap target = bitmap;
        final android.content.Context app = activity.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Result result = runPipelineWithAi(app, target);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        Activity host = ref.get();
                        if (host == null) {
                            return;
                        }
                        if (result.codes.isEmpty()) {
                            // 一个码都没认出来：原文交给弹窗，让用户自己挑
                            if (onDone != null) {
                                CodesActions.handleText(host, result.text,
                                        host.getString(R.string.codes_source_ocr), onDone);
                            }
                        } else {
                            CodesActions.handleCodes(host, result.codes, result.text,
                                    host.getString(R.string.codes_source_ocr), onDone);
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * 三路识别，取「抽到的码最多」的那一路，再用别的路补齐它漏掉的码。
     *
     * <ol>
     *   <li>原图 + 自动分页：整屏截图的主力，速度最快；</li>
     *   <li>灰度二值 + 放大 + 整块分页：宽扁裁切图、小字截图的兜底；</li>
     *   <li>逐行放大精读：前两路都空时才用，最慢但最不挑图。</li>
     * </ol>
     *
     * <p>为什么不合并去重后全留着：同一张图上不同处理会给出 23-5-8025 和 25-5-8025
     * 这种一字之差的码，全留着会让用户拿到错的取件码。</p>
     */
    /**
     * 「识别截图」入口：用户选了 AI 且配置齐全时优先走云端，失败 / 空结果再回退本地。
     *
     * <p>只影响「识别截图」和读屏截图那两条需要整屏图像的路；短信、文字层读屏
     * 本来就不经过 OCR，不会被切换影响。</p>
     */
    public static Result runPipelineWithAi(android.content.Context context, Bitmap src) {
        if (AiOcr.isReady(context)) {
            try {
                AiOcr.Result ai = AiOcr.recognize(context, src);
                if (ai != null && !ai.codes.isEmpty()) {
                    android.util.Log.i("OcrBench", "ai path codes=" + ai.codes.size()
                            + " text=" + ai.text.length() + " chars");
                    return new Result(ai.codes, ai.text);
                }
                android.util.Log.i("OcrBench", "ai path empty, fallback local");
            } catch (Throwable t) {
                android.util.Log.w("OcrBench", "ai path failed, fallback local", t);
            }
        }
        return runPipeline(context, src);
    }

    public static Result runPipeline(android.content.Context context, Bitmap src) {
        long t0 = System.currentTimeMillis();
        long msRed = 0, msFull = 0, msBlock = 0, msInv = 0;
        // 先跑红通道：微信里的取件码是蓝色链接字，按红分量二值后接近纯黑，
        // 是单路里最准的一种（实测三气泡图 4/4，原图 2/4）。让最准的一路先出结果。
        // 明暗极性：整屏偏暗（深色模式、深底气泡）时，浅字压深底，红分量二值出来
        // 是白字黑底，Tesseract 读不了，得先反相。抽样几毫秒，省掉一整趟空跑。
        boolean darkScreen = TextOcr.meanLuma(src) < DARK_LUMA;
        long tRed0 = System.currentTimeMillis();
        Bitmap red = TextOcr.redChannelScaled(src, RED_SIDE, darkScreen);
        String t3 = red == null ? "" : TextOcr.recognize(context, red, 0, false,
                TextOcr.PSM_SINGLE_BLOCK);
        java.util.List<String> c3 = CodeExtractor.extractAll(t3);
        // 浅色屏幕上也可能有深色气泡（蓝底白字的短信）：第一路空了再用反相红通道补，
        // 它比整页原图 / 三值块都快得多，原来这类图要跑满四趟。
        if (c3.isEmpty() && !darkScreen) {
            Bitmap redInv = TextOcr.redChannelScaled(src, RED_SIDE, true);
            if (redInv != null) {
                String inv = TextOcr.recognize(context, redInv, 0, false,
                        TextOcr.PSM_SINGLE_BLOCK);
                java.util.List<String> cInv = CodeExtractor.extractAll(inv);
                if (!cInv.isEmpty()) {
                    c3 = cInv;
                    t3 = inv;
                }
            }
        }
        msRed = System.currentTimeMillis() - tRed0;

        // 第二路：原图整页。它负责两件事——补红通道漏掉的码，以及提供
        // 快递公司/取件点/单号/地址所需的完整中文原文。
        // 红通道已经出码时，这一遍只用半尺寸跑：中文信息够用，耗时减半，
        // 码的最终裁决仍然由红通道加权主导。
        long tFull0 = System.currentTimeMillis();
        String t1 = c3.isEmpty()
                ? TextOcr.recognize(context, src)
                : TextOcr.recognize(context, src, 1400, false, 0);
        java.util.List<String> c1 = CodeExtractor.extractAll(t1);
        msFull = System.currentTimeMillis() - tFull0;

        java.util.List<String> merged;
        if (c3.isEmpty()) {
            merged = c1;
        } else if (c1.equals(c3)) {
            // 两路完全一致 —— 直接定稿，后面的精读一次都不跑（这是绝大多数正常截图的情况）
            merged = c3;
        } else {
            merged = mergeWeighted(c1, c3, java.util.Collections.<String>emptyList());
            // 这里原来还有一步「可疑就逐行精读」。实测四气泡图要 7 秒以上，而它唯一的价值
            // 是把 5-6-79829 认回 5-6-7989 —— 这件事加权合并已经做掉了（红通道 2 票压过
            // 原图 1 票）。为了快三倍，这一步删掉；只有前两路一个码都没读出时才走下面兜底。
        }

        // 先剪掉半截码：`15-6` 这种去掉横杠只剩 3 位的，是某一遍预处理把后半段丢了。
        // 若两路都这么读，前面的合并拦不住，得在这里裁掉；裁空了下面前两路会当「没读出」重跑。
        merged = prune(merged);

        String t2 = "";
        // 反相通道读到的原文：深底白字图里快递/取件点/地址只能从这里抽，
        // 单列一份是因为 t2 只在 merged 为空时才并入 raw，反相出码时永远轮不到它。
        String invertedRaw = "";
        java.util.List<String> c2 = java.util.Collections.emptyList();
        if (merged.isEmpty() || suspect(merged)) {
            // 前两路都没出码，或者读出来的码明显不对（末段多出数字 / 条数少于标签数）时，
            // 才动用第三路。正常情况下一次都不跑，所以不影响速度。
            long tBlock0 = System.currentTimeMillis();
            Bitmap prepared = TextOcr.prepareForBlock(src);
            t2 = prepared == null ? "" : TextOcr.recognize(context, prepared, 0, false,
                    TextOcr.PSM_SINGLE_BLOCK);
            c2 = CodeExtractor.extractAll(t2);
            msBlock = System.currentTimeMillis() - tBlock0;
            merged = voteFiltered(c1, c3, c2, suspect(merged));
        }
        if (merged.isEmpty()) {
            // 还没有？试反相：深色气泡配白字（支付宝、暗色模式聊天、部分短信助手）。
            // 这类图按常规二值出来是黑底白字，Tesseract 一概读不出。
            long tInv0 = System.currentTimeMillis();
            Bitmap inverted = TextOcr.invertBinary(src);
            if (inverted != null) {
                String t4 = TextOcr.recognize(context, inverted, 0, false,
                        TextOcr.PSM_SINGLE_BLOCK);
                java.util.List<String> c4 = CodeExtractor.extractAll(t4);
                if (!c4.isEmpty()) {
                    merged = c4;
                    if (t4.length() > 0) {
                        invertedRaw = t4;
                        t2 = t2.length() > 0 ? t2 + "\n" + t4 : t4;
                    }
                }
            }
            msInv = System.currentTimeMillis() - tInv0;
        }
        // 原文要原样带回去：快递公司、取件点、单号、地址都只能在原文里找，
        // 早先这里把结果拼成「取件码 X」再交出去，导致这些字段全空了。
        // 收尾过一遍：半截码（15-6 这种，去掉横杠只剩 3 位）不能当结果交给用户。
        // 两路都这么读时前面的合并逻辑拦不住，只能在这里统一裁掉。
        java.util.List<String> pruned = prune(merged);
        merged = pruned;
        // PP-OCR 终审：老管线靠「红通道 2 票压原图 1 票」，可两路同时把 3 读成 5 时
        // 投票也救不回来（实测 12-3-9863 → 12-5-9863）。这里再走一次读屏用的
        // PP-OCR 精读，只拿它校正「同形状、只差 1–2 位」的写法；完全一致的不动，
        // 也不新增它自己读到的码，避免精读偶发切行把相邻数字并进来。
        long tPrecise = System.currentTimeMillis();
        java.util.List<String> precise = TextOcr.screenCodes(context, src);
        if (!precise.isEmpty()) {
            merged = merged.isEmpty() ? precise : preferPrecise(merged, precise);
        }
        android.util.Log.i("OcrBench", "precise=" + precise + " merged=" + merged
                + " in " + (System.currentTimeMillis() - tPrecise) + "ms");
        String raw = t1.length() > 0 ? t1 : (t3.length() > 0 ? t3 : t2);
        if (merged.isEmpty() && t2.length() > 0) {
            raw = raw.length() > 0 ? raw + "\n" + t2 : t2;
        }
        // 反相出码时 merged 非空，t4（含快递/取件点/地址）进不了上面任何一支，
        // 单独并进 raw，否则深色气泡截图认出了码但三个 meta 字段全空。
        if (invertedRaw.length() > 0 && raw.indexOf(invertedRaw) < 0) {
            raw = raw.length() > 0 ? raw + "\n" + invertedRaw : invertedRaw;
        }
        // 埋点：每路耗时 + 总量。优化前后用同一张图对比这一行即可。
        android.util.Log.i("OcrBench", "total=" + (System.currentTimeMillis() - t0)
                + "ms red=" + msRed + " full=" + msFull + " block=" + msBlock
                + " inv=" + msInv + " src=" + src.getWidth() + "x" + src.getHeight()
                + " codes=" + merged.size() + " " + merged);
        return new Result(merged, raw);
    }

    /**
     * 加权合并三路结果。
     *
     * <p>为什么红通道算两票：微信里的取件码是蓝色链接字，按亮度转灰度只比黑字浅一点，
     * 按红分量却被压到接近纯黑——同一张图上，红通道是单路准确率最高的一种（实测三气泡
     * 图 4/4，原图 2/4）。给它双倍权重，等于在「两种读法打架」时默认相信红通道。</p>
     *
     * <p>逐行精读那一票只加给「已经存在的候选」，不开新簇——它最擅长把 5 认对，但也最容易
     * 把后面的数字并进码里（曾凭空多出 2-35-9542、5-6-792892 这种条目）。</p>
     */
    private static java.util.List<String> mergeWeighted(java.util.List<String> orig,
                                                        java.util.List<String> red,
                                                        java.util.List<String> lines) {
        java.util.List<String> codes = new java.util.ArrayList<String>();
        java.util.List<Integer> scores = new java.util.ArrayList<Integer>();
        addWeighted(codes, scores, orig, 1);
        addWeighted(codes, scores, red, 2);
        for (String line : lines) {
            int hit = indexOfSame(codes, line);
            if (hit >= 0) {
                // 逐行精读只加票、不换代表：它常把开头那一段丢掉（2-3-9342 读成 3-9342），
                // 换上去反而少一段。
                scores.set(hit, scores.get(hit) + 1);
            }
        }
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (int i = 0; i < codes.size(); i++) {
            boolean drop = false;
            for (int j = 0; j < codes.size(); j++) {
                if (i == j || !sameCode(codes.get(i), codes.get(j))) {
                    continue;
                }
                int si = scores.get(i);
                int sj = scores.get(j);
                if (sj > si || (sj == si && j < i && codes.get(j).length() < codes.get(i).length())) {
                    drop = true;
                    break;
                }
            }
            if (!drop && !out.contains(codes.get(i))) {
                out.add(codes.get(i));
            }
        }
        // 末段多认一位时无条件取短：OCR 常把 8-8-4823 读成 8-8-48235、5-6-7989 读成 5-6-79829。
        // 只要同一张图里出现过更短的写法，而它确实是这个码的前缀（只多出尾部数字），就换回短的。
        java.util.List<String> all = new java.util.ArrayList<String>();
        all.addAll(orig);
        all.addAll(red);
        all.addAll(lines);
        for (int i = 0; i < out.size(); i++) {
            String best = out.get(i);
            for (String cand : all) {
                if (isStrictPrefix(cand, best)) {
                    best = cand;
                }
            }
            out.set(i, best);
        }
        // 收尾：只被一路读到、又和某个高票码「只差一两位」的条目，判为同一张码的错读，丢掉。
        // 典型病例：真码 2-3-9342，原图读成 2-5-9542（9 与 3、5 与 3 形近），两条都留下会让
        // 用户拿到一个不存在的取件码。
        java.util.List<String> finalOut = new java.util.ArrayList<String>();
        for (String code : out) {
            boolean dup = false;
            for (String winner : out) {
                if (code.equals(winner)) {
                    continue;
                }
                if (nearMiss(code, winner) && nearMissCount(out, winner) >= 1) {
                    dup = true;
                    break;
                }
            }
            if (!dup && !finalOut.contains(code)) {
                finalOut.add(code);
            }
        }

        return finalOut.isEmpty() ? out : finalOut;
    }

    /** 同一张码的两种读法：分段形状相容、位数相同、只有 1–2 位数字不同 */
    private static boolean nearVariant(String a, String b) {
        String da = a.replaceAll("[^0-9]", "");
        String db = b.replaceAll("[^0-9]", "");
        if (da.length() != db.length() || da.length() < 4 || !compatibleShape(a, b)) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < da.length(); i++) {
            if (da.charAt(i) != db.charAt(i) && ++diff > 2) {
                return false;
            }
        }
        return diff > 0;
    }

    /** 两条写法差几个数字（调用前已确认 nearVariant） */
    private static int digitDiff(String a, String b) {
        String da = a.replaceAll("[^0-9]", "");
        String db = b.replaceAll("[^0-9]", "");
        int diff = 0;
        for (int i = 0; i < Math.min(da.length(), db.length()); i++) {
            if (da.charAt(i) != db.charAt(i)) {
                diff++;
            }
        }
        return diff + Math.abs(da.length() - db.length());
    }

    /**
     * 有争议的写法换成 PP-OCR 精读的读法；完全一致的保持不动。
     *
     * <p>PP-OCR 是整条码逐字重读，同一位上 3 / 5 的区分比 Tesseract 各样预处理稳；
     * 只替换争议项、不新增，避免精读偶发切行把相邻数字并进来。</p>
     */
    private static java.util.List<String> preferPrecise(java.util.List<String> merged,
                                                        java.util.List<String> precise) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (String code : merged) {
            String pick = code;
            int bestDiff = Integer.MAX_VALUE;
            boolean same = false;
            for (String p : precise) {
                if (p.equals(code)) {
                    same = true;
                    break;
                }
                if (!nearVariant(code, p)) {
                    continue;
                }
                int diff = digitDiff(code, p);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    pick = p;
                }
            }
            String chosen = same ? code : pick;
            if (!out.contains(chosen)) {
                out.add(chosen);
            }
        }
        return out.isEmpty() ? merged : out;
    }

    /**
     * 剪掉半截码。
     *
     * <p>去掉横杠后不足 4 位的（`15-6`、`3-4`）不是取件码，是某一遍预处理把后半段丢了。
     * 但如果整批都这么短，说明这张图真的只有短码（快递柜一位数的场景），那就原样返回。</p>
     */
    private static java.util.List<String> prune(java.util.List<String> codes) {
        if (codes.isEmpty()) {
            return codes;
        }
        java.util.List<String> keep = new java.util.ArrayList<String>();
        for (String code : codes) {
            if (code.replaceAll("[^0-9]", "").length() >= 4) {
                keep.add(code);
            }
        }
        return keep.isEmpty() ? codes : keep;
    }

    /**
     * 这批结果看起来可疑吗？
     *
     * <p>两种情况：某条码最后一段有 5 位以上（取件码末段几乎都是 4 位，多出来的是把后面的
     * 数字并进来了）；或者一条都没读到。可疑时多花一次预处理，换准确率。</p>
     */
    private static boolean suspect(java.util.List<String> codes) {
        if (codes.isEmpty()) {
            return true;
        }
        for (String code : codes) {
            String[] parts = code.split("[^0-9]+");
            if (parts.length > 0 && parts[parts.length - 1].length() >= 5) {
                return true;
            }
        }
        return false;
    }

    /** 去掉横杠后长度相同、且只有 ≤2 位不同（分段形状也要相容） */
    private static boolean nearMiss(String a, String b) {
        String x = a.replaceAll("[^0-9]", "");
        String y = b.replaceAll("[^0-9]", "");
        if (x.length() != y.length() || !compatibleShape(a, b)) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < x.length(); i++) {
            if (x.charAt(i) != y.charAt(i)) {
                diff++;
            }
        }
        return diff > 0 && diff <= 2;
    }

    /** 同簇里除自己以外还有几个写法（用来判断这个「高票码」是不是真有别的写法支持） */
    private static int nearMissCount(java.util.List<String> all, String code) {
        int n = 0;
        for (String other : all) {
            if (!other.equals(code) && sameCode(other, code)) {
                n++;
            }
        }
        return n;
    }

    private static void addWeighted(java.util.List<String> codes,
                                    java.util.List<Integer> scores,
                                    java.util.List<String> batch, int weight) {
        for (String code : batch) {
            // 碎片不收：红通道常把 15-6-6004 读成 15-6（后段整块丢失）。
            // 4 位以下不可能是取件码，收进来反而会把完整读法挤掉。
            if (code.replaceAll("[^0-9]", "").length() < 4) {
                continue;
            }
            // 只合并「一模一样」的写法；同一簇里不同写法各占一条，最后按票数决出代表，
            // 否则原图先到就会把红通道读对的那个写法挤掉。
            int exact = codes.indexOf(code);
            if (exact >= 0) {
                scores.set(exact, scores.get(exact) + weight);
            } else {
                codes.add(code);
                scores.add(weight);
            }
        }
    }

    private static int indexOfSame(java.util.List<String> codes, String code) {
        for (int i = 0; i < codes.size(); i++) {
            if (sameCode(codes.get(i), code)) {
                return i;
            }
        }
        return -1;
    }

    /** 往簇里加一批码（只用于「定集合」的两路） */
    private static void addToClusters(java.util.List<java.util.List<String>> clusters,
                                      java.util.List<java.util.List<Integer>> counts,
                                      java.util.List<String> codes) {
        for (String code : codes) {
            // 4 位以下的碎片一律不收：预处理常把 15-6-6004 读成 15-6，
            // 这种半截码一旦进簇，会靠「更短」把完整的那条顶掉。
            if (code.replaceAll("[^0-9]", "").length() < 4) {
                continue;
            }
            int hit = -1;
            for (int i = 0; i < clusters.size(); i++) {
                for (String variant : clusters.get(i)) {
                    if (sameCode(variant, code)) {
                        hit = i;
                        break;
                    }
                }
                if (hit >= 0) {
                    break;
                }
            }
            if (hit < 0) {
                java.util.List<String> variants = new java.util.ArrayList<>();
                java.util.List<Integer> tally = new java.util.ArrayList<>();
                variants.add(code);
                tally.add(1);
                clusters.add(variants);
                counts.add(tally);
            } else {
                java.util.List<String> variants = clusters.get(hit);
                java.util.List<Integer> tally = counts.get(hit);
                int idx = variants.indexOf(code);
                if (idx >= 0) {
                    tally.set(idx, tally.get(idx) + 1);
                } else {
                    variants.add(code);
                    tally.add(1);
                }
            }
        }
    }

    /**
     * 三路结果投票合并。
     *
     * <p>同一张图不同处理会给出 `2-3-9342` 和 `2-5-9542` 这种一字之差的码，也可能多认出一位
     * 数字（`8-8-4823` → `8-8-48235`）。规则：</p>
     * <ul>
     *   <li><b>码的集合</b>只由前两路（原图、二值放大）决定：逐行精读只参与投票，不许新增，
     *       否则它切行时并进来的相邻数字会凭空多出一条码（一张图 3 条识别成 5 条）；</li>
     *   <li>两串相差 1 位以内、或一串包含另一串 → 认为是同一个码的两个认法；</li>
     *   <li>同一簇里票多的赢；票数相同时取短的（多认一位比少认一位常见得多）；</li>
     *   <li>保留首次出现的先后顺序。</li>
     * </ul>
     */
    private static java.util.List<String> voteFiltered(java.util.List<String> c1,
                                                       java.util.List<String> c2,
                                                       java.util.List<String> extra,
                                                       boolean allowAdd) {
        java.util.List<java.util.List<String>> clusters = new java.util.ArrayList<>();
        java.util.List<java.util.List<Integer>> counts = new java.util.ArrayList<>();

        addToClusters(clusters, counts, c1);
        addToClusters(clusters, counts, c2);
        if (allowAdd) {
            // 前两路明显漏读（末段多出数字、或者条数比标签数少）时，允许第三路补进新的码。
            // 不然后面几种预处理读到的那条永远补不上来——之前靠逐行精读补，代价三秒。
            addToClusters(clusters, counts, extra);
        } else {
            // 只给已有簇加票，不新增
            for (String code : extra) {
                for (int i = 0; i < clusters.size(); i++) {
                    java.util.List<String> variants = clusters.get(i);
                    boolean like = false;
                    for (String variant : variants) {
                        if (sameCode(variant, code)) {
                            like = true;
                            break;
                        }
                    }
                    if (like) {
                        java.util.List<Integer> tally = counts.get(i);
                        int idx = variants.indexOf(code);
                        if (idx >= 0) {
                            tally.set(idx, tally.get(idx) + 1);
                        } else {
                            variants.add(code);
                            tally.add(1);
                        }
                        break;
                    }
                }
            }
        }

        java.util.List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < clusters.size(); i++) {
            java.util.List<String> variants = clusters.get(i);
            java.util.List<Integer> tally = counts.get(i);
            String best = variants.get(0);
            int bestVotes = tally.get(0);
            for (int k = 1; k < variants.size(); k++) {
                int v = tally.get(k);
                String candidate = variants.get(k);
                boolean win = v > bestVotes
                        || (v == bestVotes && shorter(candidate, best));
                if (win) {
                    best = candidate;
                    bestVotes = v;
                }
            }
            // 多认出一位（8-8-4823 → 8-8-48235）是 OCR 最常见的错法：只要有更短的
            // 同簇成员是它的前缀，就无条件取短的，票数再多也不认长的。
            for (String variant : variants) {
                if (isStrictPrefix(variant, best)) {
                    best = variant;
                }
            }
            // 反过来：开头少认一段（2-3-9342 → 3-9342）也要纠正回来。
            // 少一段比多一位更少见，但只要同簇里有「多了开头那几位纯数字」的写法，
            // 就认定它是完整的那个——三段式取件码的第一段就这么丢过。
            for (String variant : variants) {
                if (isLongerTail(variant, best)) {
                    best = variant;
                }
            }
            out.add(best);
        }
        return out;
    }

    /** 两串像不像同一个码 */
    private static boolean sameCode(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        String da = a.replaceAll("[^0-9]", "");
        String db = b.replaceAll("[^0-9]", "");
        if (da.equals(db)) {
            return true;
        }
        if (da.contains(db) || db.contains(da)) {
            // 包含关系只认「整条码 vs 少读一段」：短的那条至少 4 位，且是长条的开头或结尾。
            // 否则 15-6 这种碎片会把 15-6-6004 吃掉。
            String s = da.length() <= db.length() ? da : db;
            String l = da.length() <= db.length() ? db : da;
            return s.length() >= 4 && (l.startsWith(s) || l.endsWith(s));
        }
        if (Math.abs(da.length() - db.length()) > 1) {
            return false;
        }
        // 形状先要说得通：段数相同、除末段外每段等长、末段最多差一位。
        // 反例（用户实测）：拼多多同一屏的 1-5-6001 与 15-6-6004，数字串 156001 / 1566004
        // 前 6 位只差 2 个数字，早先被并成一簇，第二个取件码就丢了。
        if (!compatibleShape(a, b)) {
            return false;
        }
        int n = Math.min(da.length(), db.length());
        int diff = 0;
        for (int i = 0; i < n; i++) {
            if (da.charAt(i) != db.charAt(i)) {
                diff++;
            }
        }
        return diff <= 2;
    }

    /**
     * 两种写法的分段形状是否相容：段数相同、除最后一段外每段长度相同，
     * 最后一段最多差一位（末段多认/少认一位是最常见的 OCR 形态）。
     */
    private static boolean compatibleShape(String a, String b) {
        // 分隔符不一定是 ASCII 横杠——Tesseract 可能认成全角「－」或 Unicode 连字符，
        // 所以按「非数字」切，而不是按 '-' 切。
        String[] x = a.split("[^0-9]+");
        String[] y = b.split("[^0-9]+");
        if (x.length != y.length || x.length == 0) {
            return false;
        }
        for (int i = 0; i < x.length - 1; i++) {
            if (x[i].length() != y[i].length()) {
                return false;
            }
        }
        int lx = x[x.length - 1].length();
        int ly = y[y.length - 1].length();
        return lx == ly || Math.abs(lx - ly) == 1;
    }

    /**
     * 同簇里谁当代表。
     *
     * <p>只在「两种错法」之间挑：末段多认一位（8-8-4823 vs 8-8-48235）取短的；
     * 开头少认一段（2-3-9342 vs 3-9342）取长的——后者曾被「短的优先」误伤，
     * 结果把三条气泡图的第一段数字丢掉。</p>
     */
    private static boolean shorter(String candidate, String current) {
        String a = candidate.replaceAll("[^0-9]", "");
        String b = current.replaceAll("[^0-9]", "");
        if (a.equals(b)) {
            return false;
        }
        // 一方是另一方的后缀 → 取更长的（前面那段数字不能丢）
        if (b.endsWith(a)) {
            return false;
        }
        if (a.endsWith(b)) {
            return true;
        }
        return a.length() < b.length();
    }

    /** short 是不是 long 的前缀（去横杠、且严格更短） */
    private static boolean isStrictPrefix(String shortCode, String longCode) {
        // 形状必须对得上：`15-6` 是 `1-5-6001` 的字符前缀，但它少了一整段，
        // 不是「末段多认一位」，不能拿它替换完整的那条。
        if (!compatibleShape(shortCode, longCode)) {
            return false;
        }
        String a = shortCode.replaceAll("[^0-9]", "");
        String b = longCode.replaceAll("[^0-9]", "");
        return a.length() < b.length() && b.startsWith(a);
    }

    /** long 是不是「short 前面多出 1–3 位纯数字」（2-3-9342 相对 3-9342） */
    private static boolean isLongerTail(String longCode, String shortCode) {
        String a = longCode.replaceAll("[^0-9]", "");
        String b = shortCode.replaceAll("[^0-9]", "");
        if (a.length() <= b.length() || a.length() - b.length() > 3) {
            return false;
        }
        if (!a.endsWith(b)) {
            return false;
        }
        String head = a.substring(0, a.length() - b.length());
        for (int i = 0; i < head.length(); i++) {
            if (head.charAt(i) < '0' || head.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** 按需采样解码，长边压到 {@link #MAX_SIDE} 以内 */
    public static Bitmap decode(Activity activity, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = activity.getContentResolver().openInputStream(uri);
        try {
            BitmapFactory.decodeStream(in, null, bounds);
        } finally {
            closeQuietly(in);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        int longSide = Math.max(bounds.outWidth, bounds.outHeight);
        // 取「解出来还不小于 MAX_SIDE」的最大采样率：宁可解大一点再精确缩，
        // 也不要因为 inSampleSize 只能翻倍而把字缩没。
        while (longSide / (sample * 2) >= MAX_SIDE) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        in = activity.getContentResolver().openInputStream(uri);
        Bitmap bitmap;
        try {
            bitmap = BitmapFactory.decodeStream(in, null, opts);
        } finally {
            closeQuietly(in);
        }
        return shrink(bitmap);
    }

    /** 解码失败也要关流，避免反复选到坏图累积泄漏文件描述符 */
    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (Throwable ignored) {
            // 已经关了
        }
    }

    /** inSampleSize 只能取 2 的幂，这里再补一次精确缩放，把长边落到 MAX_SIDE 以内 */
    private static Bitmap shrink(Bitmap src) {
        if (src == null) {
            return null;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        int longSide = Math.max(w, h);
        if (longSide <= MAX_SIDE) {
            return src;
        }
        float k = MAX_SIDE / (float) longSide;
        Bitmap out = Bitmap.createScaledBitmap(src, Math.round(w * k), Math.round(h * k), true);
        if (out != src) {
            src.recycle();
        }
        return out;
    }
}
