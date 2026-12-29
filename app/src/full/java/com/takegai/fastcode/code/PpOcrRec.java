package com.takegai.fastcode.code;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * PP-OCRv4 识别模型：只做「给一行图、读出这行的字」，不做检测。
 *
 * <p>版面还是 Tesseract 在找（哪一行有码、候选框在哪），这一步只把候选行
 * 重新读一遍。Tesseract 对中文界面的三位横杠码经常把 9 读成 7、把尾字粘进码里，
 * PP-OCR 的识别头在同一批截图上 84-1-9252 / 034298 / 12-3-9863 全是 0.99 以上。</p>
 *
 * <p>模型只有 10.8MB，字符表直接存在 ONNX 的 metadata 里，不需要另带字典。
 * 没网也能用；只在 standard / pro 两个带识屏的档位打包，lite 不引。</p>
 */
public final class PpOcrRec {

    private static final String TAG = "FastCodeScreen";
    private static final String ASSET = "ppocr/rec.onnx";
    private static final String DIR = "ppocr";
    private static final String FILE = "rec.onnx";
    private static final int HEIGHT = 48;
    private static final int MIN_WIDTH = 320;
    private static final int MAX_WIDTH = 800;

    private static OrtEnvironment env;
    private static OrtSession session;
    private static String[] dict;
    private static boolean failed;
    private static boolean inited;

    private PpOcrRec() {
    }

    public static final class Result {
        public final String text;
        public final float conf;

        Result(String text, float conf) {
            this.text = text;
            this.conf = conf;
        }
    }

    /** 后台预热：拷模型、建 session。真正识别时就不用再等这一两秒 */
    public static void warmUp(Context context) {
        if (context == null) {
            return;
        }
        ensure(context.getApplicationContext());
    }

    /** 读一行。失败/模型没打包时返回 null，调用方继续用 Tesseract。 */
    public static Result read(Context context, Bitmap crop) {
        if (crop == null || crop.getWidth() < 8 || crop.getHeight() < 8) {
            return null;
        }
        if (!ensure(context) || session == null) {
            return null;
        }
        Bitmap scaled = null;
        try {
            int w = crop.getWidth();
            int h = crop.getHeight();
            int need = (int) Math.ceil(HEIGHT * (w / (float) h));
            need = Math.max(1, Math.min(MAX_WIDTH, need));
            int inputW = Math.max(MIN_WIDTH, need);
            int drawW = Math.min(need, inputW);
            scaled = Bitmap.createScaledBitmap(crop, drawW, HEIGHT, true);
            float[] data = new float[3 * HEIGHT * inputW];
            int[] px = new int[drawW * HEIGHT];
            scaled.getPixels(px, 0, drawW, 0, 0, drawW, HEIGHT);
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < drawW; x++) {
                    int c = px[y * drawW + x];
                    int i = y * inputW + x;
                    data[i] = (((c >> 16) & 0xFF) / 127.5f) - 1f;
                    data[HEIGHT * inputW + i] = (((c >> 8) & 0xFF) / 127.5f) - 1f;
                    data[2 * HEIGHT * inputW + i] = ((c & 0xFF) / 127.5f) - 1f;
                }
            }
            long[] shape = new long[]{1, 3, HEIGHT, inputW};
            OnnxTensor input = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
            OrtSession.Result out = null;
            try {
                out = session.run(Collections.singletonMap("x", input));
                OnnxTensor tensor = (OnnxTensor) out.get(0);
                long[] os = tensor.getInfo().getShape();
                if (os.length != 3) {
                    return null;
                }
                int steps = (int) os[1];
                int classes = (int) os[2];
                FloatBuffer fb = tensor.getFloatBuffer();
                StringBuilder sb = new StringBuilder();
                float sum = 0;
                int n = 0;
                int prev = -1;
                for (int t = 0; t < steps; t++) {
                    int base = t * classes;
                    int best = 0;
                    float bestP = -Float.MAX_VALUE;
                    for (int c = 0; c < classes; c++) {
                        float p = fb.get(base + c);
                        if (p > bestP) {
                            bestP = p;
                            best = c;
                        }
                    }
                    if (best != 0 && best != prev) {
                        String ch = charOf(best);
                        if (ch != null) {
                            sb.append(ch);
                            sum += bestP;
                            n++;
                        }
                    }
                    prev = best;
                }
                if (sb.length() == 0) {
                    return null;
                }
                float conf = n == 0 ? 0 : sum / n;
                return new Result(sb.toString(), conf);
            } finally {
                if (out != null) {
                    out.close();
                }
                input.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "ppocr read failed: " + t.getClass().getSimpleName());
            return null;
        } finally {
            if (scaled != null) {
                scaled.recycle();
            }
        }
    }

    private static String charOf(int idx) {
        if (dict == null || idx < 1 || idx > dict.length) {
            return null;
        }
        return dict[idx - 1];
    }

    private static synchronized boolean ensure(Context context) {
        if (inited) {
            return !failed;
        }
        inited = true;
        try {
            Context app = context.getApplicationContext();
            File dir = new File(app.getFilesDir(), DIR);
            if (!dir.exists() && !dir.mkdirs()) {
                failed = true;
                return false;
            }
            File file = new File(dir, FILE);
            if (!file.exists() || file.length() < 1024 * 1024) {
                File tmp = new File(dir, FILE + ".tmp");
                try (InputStream in = app.getAssets().open(ASSET);
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[64 * 1024];
                    int len;
                    while ((len = in.read(buf)) > 0) {
                        out.write(buf, 0, len);
                    }
                }
                if (file.exists() && !file.delete()) {
                    failed = true;
                    return false;
                }
                if (!tmp.renameTo(file)) {
                    failed = true;
                    return false;
                }
            }
            env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(2);
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = env.createSession(file.getAbsolutePath(), opts);
            Map<String, String> meta = session.getMetadata().getCustomMetadata();
            String chars = meta == null ? null : meta.get("character");
            if (chars == null || chars.length() == 0) {
                failed = true;
                return false;
            }
            String[] lines = chars.split("\n");
            List<String> list = new ArrayList<String>(lines.length + 1);
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].length() > 0) {
                    list.add(lines[i]);
                }
            }
            // 与 PaddleOCR 的 CTCLabelDecode 一致：0 是 blank，末尾补一个空格字符
            list.add(" ");
            dict = list.toArray(new String[0]);
            Log.i(TAG, "ppocr ready: dict=" + dict.length);
            return true;
        } catch (Throwable t) {
            failed = true;
            Log.w(TAG, "ppocr init failed: " + t.getClass().getSimpleName()
                    + " " + t.getMessage());
            return false;
        }
    }
}
