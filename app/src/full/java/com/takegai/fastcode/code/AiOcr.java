package com.takegai.fastcode.code;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Base64;
import android.util.Log;

import com.takegai.fastcode.ThemeManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云端 AI 识别：把截图发给用户自己填的 OpenAI 兼容视觉接口。
 *
 * <p>只在这两种情况下走这里：用户在设置里选了「AI 识别」，并且地址 / Key / 模型
 * 三项都填了。接口失败、超时、返回不认识的格式时，调用方会自动退回本地的
 * Tesseract + PP-OCR，不会因为网络问题把「读这一屏」变成不可用。</p>
 *
 * <p>图片只在用户点「读这一屏」或「识别截图」时发送；这个类本身不写盘。
 * 发给哪个服务器完全由用户填的地址决定。API Key 只存在应用私有偏好里。</p>
 */
public final class AiOcr {

    private static final String TAG = "FastCodeScreen";

    /** 上传前把截图长边压到 1920：小字更清楚，单张通常 250–450KB */
    private static final int MAX_SIDE = 1920;
    private static final int JPEG_QUALITY = 88;
    private static final int CONNECT_TIMEOUT_MS = 10000;
    /** 识别别拖太久：超过 25 秒还没回，直接回退本地，比让用户干等一分钟强 */
    private static final int READ_TIMEOUT_MS = 25000;
    /** 测试接口只发一张 96×96 的生成图，15 秒足够 */
    private static final int TEST_TIMEOUT_MS = 15000;

    private AiOcr() {
    }

    /** 一次 AI 识别的结果 */
    public static final class Result {
        public final List<String> codes;
        /** 模型转写的屏幕文字，用来补快递公司 / 驿站 / 地址 */
        public final String text;
        /** 每个码自己的上下文（码 + 公司 + 驿站），没有结构化信息时是整段原文 */
        public final Map<String, String> hints;

        Result(List<String> codes, String text, Map<String, String> hints) {
            this.codes = codes;
            this.text = text;
            this.hints = hints;
        }
    }

    /** 三项配置都填了没有（不看当前选的是不是 AI） */
    public static boolean configured(Context context) {
        return ThemeManager.getAiBase(context).length() > 0
                && ThemeManager.getAiKey(context).length() > 0
                && ThemeManager.getAiModel(context).length() > 0;
    }

    /** 当前选的是 AI，并且配置齐全 */
    public static boolean isReady(Context context) {
        return ThemeManager.getOcrEngine(context) == ThemeManager.OCR_AI
                && configured(context);
    }

    /**
     * 同步识别，必须在后台线程调用。
     *
     * @return 永不为 null；没有认出码时 {@code codes} 为空
     * @throws Exception 网络失败、HTTP 非 2xx、返回内容无法解析
     */
    public static Result recognize(Context context, Bitmap src) throws Exception {
        if (src == null) {
            return new Result(new ArrayList<String>(), "", new LinkedHashMap<String, String>());
        }
        if (!hasNetwork(context)) {
            throw new IOException("无网络");
        }
        long t0 = System.currentTimeMillis();
        String request = buildRequest(ThemeManager.getAiModel(context), src,
                SYSTEM_PROMPT, USER_PROMPT);
        String body = send(ThemeManager.getAiBase(context), ThemeManager.getAiKey(context),
                request, READ_TIMEOUT_MS);
        Result result = parse(body);
        Log.i(TAG, "ai ocr " + (System.currentTimeMillis() - t0) + "ms codes="
                + result.codes.size() + " text=" + result.text.length() + " chars");
        return result;
    }

    /**
     * 测试接口：发一张生成的测试图，确认地址、Key、模型能正常返回。
     *
     * <p>不读用户屏幕，也不改已保存的配置；只验证「这个接口能不能用」。
     * 网络失败、HTTP 非 2xx、返回内容为空都会抛异常，给设置页显示原因。</p>
     */
    public static void test(Context context, String base, String key, String model)
            throws Exception {
        if (!hasNetwork(context)) {
            throw new IOException("无网络");
        }
        // 96x96 对某些视觉模型/中转站来说太小，会被当成无效图片直接 400。
        // 用一张 512x512 的测试图，和真实截图尺寸更接近。
        Bitmap bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(96);
        canvas.drawText("TEST", 150, 280, paint);
        try {
            String request = buildRequest(model, bmp, TEST_SYSTEM_PROMPT, TEST_USER_PROMPT);
            String body = send(base, key, request, TEST_TIMEOUT_MS);
            String content = contentOf(body);
            if (content.trim().length() == 0) {
                throw new IOException("返回内容为空");
            }
            Log.i(TAG, "ai test ok: " + clip(content));
        } finally {
            bmp.recycle();
        }
    }

    /** 有没有可用网络：没有就立刻回退，别让 10 秒的连接超时白等 */
    public static boolean hasNetwork(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            return info == null || info.isConnected();
        } catch (Throwable t) {
            // 查不到状态（比如没给 ACCESS_NETWORK_STATE）就当有网，让请求自己失败
            return true;
        }
    }

    /** 把异常翻成能给用户看的一行原因 */
    public static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        if (t instanceof java.net.SocketTimeoutException) {
            return "连接超时";
        }
        if (t instanceof java.net.UnknownHostException) {
            return "域名解析失败";
        }
        if (t instanceof java.net.ConnectException) {
            return "连接失败";
        }
        String msg = t.getMessage();
        if (msg == null || msg.trim().length() == 0) {
            return "网络错误";
        }
        if (msg.startsWith("HTTP ")) {
            // 把中转站返回的 error body 一起显示出来：只给一个 HTTP 400
            // 用户根本不知道是模型不支持图片、Key 没权限还是参数被拒。
            return clip(msg);
        }
        return clip(msg);
    }

    /** 统一发请求：超时、HTTP 状态、错误体都在这里处理 */
    private static String send(String base, String key, String request, int readTimeout)
            throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint(base)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            OutputStream out = conn.getOutputStream();
            try {
                out.write(request.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            int http = conn.getResponseCode();
            InputStream in = http >= 200 && http < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(in);
            if (http < 200 || http >= 300) {
                throw new IOException("HTTP " + http + ": " + clip(body));
            }
            return body;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 用户可能填到 /v1，也可能直接填完整的 /chat/completions */
    private static String endpoint(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (b.endsWith("/chat/completions")) {
            return b;
        }
        return b + "/chat/completions";
    }

    private static String buildRequest(String model, Bitmap src,
                                       String systemPrompt, String userPrompt) throws Exception {
        Bitmap scaled = fit(src);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        try {
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg);
        } finally {
            if (scaled != src) {
                scaled.recycle();
            }
        }
        String base64 = Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("temperature", 0);
        body.put("max_tokens", 1600);

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", systemPrompt));

        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("type", "text").put("text", userPrompt));
        JSONObject image = new JSONObject();
        image.put("url", "data:image/jpeg;base64," + base64);
        parts.put(new JSONObject().put("type", "image_url").put("image_url", image));
        messages.put(new JSONObject().put("role", "user").put("content", parts));

        body.put("messages", messages);
        return body.toString();
    }

    private static final String TEST_SYSTEM_PROMPT =
            "你是接口连通性测试助手。看到图片后只回复 OK，不要解释。";
    private static final String TEST_USER_PROMPT = "这张图里有什么字？只回复 OK。";

    private static final String SYSTEM_PROMPT =
            "你是只做取件码识别的 OCR 助手。看一张手机截图，找出所有取件码，并转写相关文字。"
                    + "只输出一个 JSON 对象，不要 markdown 代码块，不要解释。"
                    + "格式：{\"codes\":[{\"code\":\"84-1-9252\",\"courier\":\"中通\","
                    + "\"place\":\"XX驿站\",\"address\":\"XX省XX市XX区XX路\"}],"
                    + "\"text\":\"与取件有关的逐行文字\"}。"
                    + "规则："
                    + "1. code 必须与截图完全一致，保留横杠，不补零、不改数字；"
                    + "2. 常见取件码形如 12-3-9863、84-1-9252、034298、583716；"
                    + "3. 不要把时间（14:00）、状态栏数字、手机尾号、运单号、金额当成取件码；"
                    + "4. 一屏有几条就全部列出，按从上到下顺序；"
                    + "5. courier 是快递公司（中通/韵达/申通/圆通/极兔/顺丰/京东/邮政/菜鸟等），"
                    + "place 是驿站或快递柜名称，address 是取件地址，看不清就留空；"
                    + "6. text 尽量逐行转写与取件有关的文字，保留公司、驿站、地址，不要总结。";

    private static final String USER_PROMPT =
            "识别这张截图里的所有取件码，按约定只返回 JSON。";

    private static Result parse(String body) throws Exception {
        JSONObject root = new JSONObject(body);
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            return empty();
        }
        String content = contentOf(body);
        if (content.trim().length() == 0) {
            return empty();
        }
        String json = extractJson(content);
        JSONObject obj = null;
        if (json != null) {
            try {
                obj = new JSONObject(json);
            } catch (Throwable t) {
                Log.w(TAG, "ai json parse failed: " + clip(json));
            }
        }
        if (obj == null) {
            // 模型没按约定返回 JSON：直接把原文里的码抽出来，别白跑一趟网络
            List<String> plain = new ArrayList<String>();
            for (String code : CodeExtractor.extractScreenAll(content)) {
                if (code != null && code.length() > 0 && TextOcr.aiCodeOk(code)
                        && !plain.contains(code)) {
                    plain.add(code);
                }
            }
            if (!plain.isEmpty()) {
                Log.i(TAG, "ai plain text codes=" + plain.size());
                Map<String, String> hints = new LinkedHashMap<String, String>();
                for (String code : plain) {
                    hints.put(code, code + "\n" + content);
                }
                return new Result(plain, content, hints);
            }
            Log.w(TAG, "ai response is not json, chars=" + content.length());
            return empty();
        }

        String transcript = obj.optString("text", "").trim();
        List<String> codes = new ArrayList<String>();
        Map<String, String> hints = new LinkedHashMap<String, String>();
        JSONArray items = obj.optJSONArray("codes");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                Object item = items.opt(i);
                String raw;
                String courier = "";
                String place = "";
                String address = "";
                if (item instanceof JSONObject) {
                    JSONObject one = (JSONObject) item;
                    raw = one.optString("code", "");
                    courier = one.optString("courier", "").trim();
                    place = one.optString("place", "").trim();
                    address = one.optString("address", "").trim();
                } else {
                    raw = String.valueOf(item);
                }
                String code = normalizeCode(raw);
                if (code.length() == 0 || codes.contains(code)) {
                    continue;
                }
                if (!TextOcr.aiCodeOk(code)) {
                    Log.i(TAG, "ai skip implausible code");
                    continue;
                }
                codes.add(code);
                hints.put(code, hintFor(code, courier, place, address, transcript));
            }
        }

        // 模型没按结构返回、但 text 里有码：用本地那套成熟的抽码规则兜底
        if (codes.isEmpty() && transcript.length() > 0) {
            List<String> extracted = CodeExtractor.extractScreenAll(transcript);
            for (String code : extracted) {
                if (code != null && code.length() > 0 && !codes.contains(code)) {
                    codes.add(code);
                    hints.put(code, transcript);
                }
            }
        }

        String text = transcript.length() > 0 ? transcript : buildText(codes, hints);
        return new Result(codes, text, hints);
    }

    private static Result empty() {
        return new Result(new ArrayList<String>(), "",
                new LinkedHashMap<String, String>());
    }

    /** 取 choices[0].message.content，兼容字符串和分段数组两种返回 */
    private static String contentOf(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                return "";
            }
            JSONObject choice = choices.optJSONObject(0);
            JSONObject message = choice == null ? null : choice.optJSONObject("message");
            return message == null ? "" : contentString(message.opt("content"));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 兼容 content 是字符串和 content 是 [{type:text,...}] 两种返回 */
    private static String contentString(Object content) {
        if (content == null) {
            return "";
        }
        if (content instanceof String) {
            return (String) content;
        }
        if (content instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) content;
            for (int i = 0; i < arr.length(); i++) {
                Object part = arr.opt(i);
                if (part instanceof JSONObject) {
                    String t = ((JSONObject) part).optString("text", "");
                    if (t.length() > 0) {
                        sb.append(t);
                    }
                } else if (part != null) {
                    sb.append(part);
                }
            }
            return sb.toString();
        }
        return String.valueOf(content);
    }

    /** 去掉 ```json 围栏，只留最外层 JSON */
    private static String extractJson(String text) {
        String s = text.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl >= 0) {
                s = s.substring(nl + 1);
            }
            int end = s.lastIndexOf("```");
            if (end >= 0) {
                s = s.substring(0, end);
            }
            s = s.trim();
        }
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        return start < 0 || end <= start ? null : s.substring(start, end + 1);
    }

    /** 整串就是一个码：三段式 / 两段式 / 4~8 位纯数字 */
    private static final Pattern CODE_FULL = Pattern.compile(
            "\\d{1,3}(?:-\\d{1,6}){1,3}|\\d{4,8}");

    /**
     * 前面粘了 logo 字母 / 标签时的兜底：只在末尾取一段码。
     *
     * <p>起始位置不能是数字：否则 2026-11-14 会被从中间截成 26-11-14，
     * 123456789 这种运单号也可能被截出 8 位当码。</p>
     */
    private static final Pattern CODE_AT_END = Pattern.compile(
            "(?:(?<![0-9A-Za-z])\\d{4,8}|(?<![0-9])\\d{1,3}(?:-\\d{1,2}-\\d{1,5}))$");

    /** 2026-11-14 这种日期不是取件码 */
    private static final Pattern DATE_LIKE = Pattern.compile("\\d{4}-\\d{1,2}-\\d{1,2}");

    /** 20261127 这种八位日期也不是 */
    private static final Pattern DATE8_LIKE = Pattern.compile(
            "(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])");

    private static String normalizeCode(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim()
                .replace('－', '-')
                .replace('—', '-')
                .replace('–', '-')
                .replaceAll("\\s+", "")
                .replaceAll("^[^0-9A-Za-z]+|[^0-9A-Za-z]+$", "");
        String code;
        if (CODE_FULL.matcher(s).matches()) {
            code = s;
        } else {
            Matcher m = CODE_AT_END.matcher(s);
            code = m.find() ? m.group() : "";
        }
        if (code.length() == 0 || DATE_LIKE.matcher(code).matches()
                || DATE8_LIKE.matcher(code).matches()) {
            return "";
        }
        return code;
    }

    /**
     * 给一条码拼上下文。
     *
     * <p>公司 / 驿站放在码下面两行内：{@code ScreenHarvest.scopeOf} 只取码上下各两行，
     * 放太远会被裁掉。地址和驿站放同一行，位置规则仍能从整行里认出地址。</p>
     */
    private static String hintFor(String code, String courier, String place,
                                  String address, String transcript) {
        StringBuilder sb = new StringBuilder(code);
        boolean structured = false;
        if (courier.length() > 0) {
            sb.append('\n').append(courier);
            structured = true;
        }
        if (place.length() > 0 || address.length() > 0) {
            sb.append('\n');
            if (place.length() > 0) {
                sb.append(place);
            }
            if (address.length() > 0) {
                if (place.length() > 0) {
                    sb.append(' ');
                }
                sb.append(address);
            }
            structured = true;
        }
        if (!structured && transcript.length() > 0) {
            sb.append('\n').append(transcript);
        }
        return sb.toString();
    }

    private static String buildText(List<String> codes, Map<String, String> hints) {
        StringBuilder sb = new StringBuilder();
        for (String code : codes) {
            String hint = hints.get(code);
            if (hint == null || hint.length() == 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(hint).append('\n');
        }
        return sb.toString();
    }

    private static Bitmap fit(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int longSide = Math.max(w, h);
        if (longSide <= MAX_SIDE) {
            return src;
        }
        float k = MAX_SIDE / (float) longSide;
        return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(w * k)),
                Math.max(1, Math.round(h * k)), true);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String clip(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= 240 ? one : one.substring(0, 240);
    }
}
