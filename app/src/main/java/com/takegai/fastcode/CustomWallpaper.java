package com.takegai.fastcode;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 自定义壁纸：用户从系统图库选一张图，铺在页面背景上。
 *
 * <p>与 {@link WallpaperTint}（从系统壁纸取色改角色色）是两件事，互不影响。</p>
 *
 * <p>选中的图不会直接引用图库 URI——那种授权随时可能失效。这里在后台线程
 * 降采样、按 EXIF 转正、压成 JPEG 后复制到应用私有目录，之后只认这份本地文件。
 * 页面背景用 {@link WallpaperDrawable} center-crop 铺满，再盖一层薄纱，
 * 保证任何图片上标题和正文都还能读。</p>
 */
public final class CustomWallpaper {

    /** 选图的 requestCode，与 OCR 的 0x0C01 错开 */
    public static final int REQUEST_PICK = 0x0C02;

    private static final String DIR = "wallpaper";
    private static final String FILE_NAME = "custom_wallpaper.jpg";
    /** 存图长边上限：1600 足够 1080p/2K 屏铺满，几十 MB 的原图也不会把内存吃穿 */
    private static final int MAX_SIDE = 1600;

    /** 解码后的位图缓存，按 token 失效；换图时只换引用，不回收旧图 */
    private static Bitmap cache;
    private static int cacheToken = Integer.MIN_VALUE;

    /**
     * 第一次解码放到后台线程。
     *
     * <p>以前 {@link #pageBackground} 在首页第一次取背景时同步 decodeFile，
     * 一张 1600px 的 JPEG 要几十毫秒，正好压在第一帧上。现在先返回 null 让页面
     * 用底色兜底，后台解完再回调 {@link #observe} 注册的观察者重铺壁纸。</p>
     */
    private static boolean loading;
    /** 已经尝试过解码的 token：文件坏掉时不至于每次换肤都再开一条线程 */
    private static int attemptToken = Integer.MIN_VALUE;
    private static final java.util.ArrayList<java.lang.ref.WeakReference<Runnable>>
            readyListeners = new java.util.ArrayList<java.lang.ref.WeakReference<Runnable>>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private CustomWallpaper() {
    }

    /** 打开系统图库选图（SAF，不需要存储权限） */
    public static void pick(Activity activity) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            activity.startActivityForResult(intent, REQUEST_PICK);
        } catch (Exception e) {
            UiToast.show(activity, R.string.custom_wallpaper_failed);
        }
    }

    /**
     * 在 onActivityResult 里调：后台复制并处理图片，完成后主线程弹提示并回调。
     * 用户取消选图时什么都不做。
     */
    public static void handleResult(final Activity activity, int resultCode, Intent data,
                                    final Runnable onApplied) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        final Context app = activity.getApplicationContext();
        final Uri source = uri;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = importUri(app, source);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            UiToast.show(app, R.string.custom_wallpaper_done);
                            if (onApplied != null) {
                                onApplied.run();
                            }
                        } else {
                            UiToast.show(app, R.string.custom_wallpaper_failed);
                        }
                    }
                });
            }
        }).start();
    }

    /** 清除：偏好归零 + 删本地文件；页面按新 skinKey 回落默认底色 */
    public static void clear(Context context) {
        ThemeManager.setCustomWallpaper(context, false);
        synchronized (CustomWallpaper.class) {
            cache = null;
            cacheToken = Integer.MIN_VALUE;
        }
        File dir = new File(context.getFilesDir(), DIR);
        File file = new File(dir, FILE_NAME);
        try {
            if (file.exists()) {
                file.delete();
            }
            // 目录空了就一起收掉，不在私有目录留空壳
            if (dir.exists() && dir.list() != null && dir.list().length == 0) {
                dir.delete();
            }
        } catch (Throwable ignored) {
            // 删不掉也不影响：token 已归零，下次选图会覆盖
        }
    }

    /** 当前是否真的有壁纸会画出来：已设置且透明度没拉到 100 */
    public static boolean isShown(Context context) {
        return ThemeManager.hasCustomWallpaper(context)
                && ThemeManager.getWallpaperTransparency(context) < 100;
    }

    /**
     * 页面背景。未设置、完全透明或本地文件读不出来时返回 null，调用方回落原样式。
     *
     * <p>位图还没解码时也返回 null，同时踢一次后台解码；解完会通知
     * {@link #observe} 注册的观察者重新取一次背景。</p>
     */
    public static Drawable pageBackground(Context context, boolean dark) {
        if (!isShown(context)) {
            return null;
        }
        Bitmap bitmap = bitmap(context);
        if (bitmap == null) {
            requestBitmap(context);
            return null;
        }
        int transparency = ThemeManager.getWallpaperTransparency(context);
        int alpha = Math.round((100 - transparency) * 255f / 100f);
        // 底色用当前 M3 surface（含壁纸取色的染色）：壁纸按透明度叠在上面，
        // 透明度越高越接近纯底色，和状态栏透明后的页面顶部是同一个颜色
        return new WallpaperDrawable(bitmap, M3.color(context, M3.SURFACE), alpha);
    }

    /** 只读内存缓存，不碰磁盘；主线程可以放心调 */
    private static Bitmap bitmap(Context context) {
        int token = ThemeManager.getCustomWallpaperToken(context);
        synchronized (CustomWallpaper.class) {
            if (cache != null && !cache.isRecycled() && cacheToken == token) {
                return cache;
            }
        }
        return null;
    }

    /**
     * 注册「壁纸已就绪」回调。回调在主线程执行，只持有弱引用，
     * 页面销毁后不会阻止回收。重复注册同一个实例是幂等的。
     */
    public static void observe(Runnable listener) {
        if (listener == null) {
            return;
        }
        synchronized (CustomWallpaper.class) {
            for (java.lang.ref.WeakReference<Runnable> ref : readyListeners) {
                if (ref.get() == listener) {
                    return;
                }
            }
            readyListeners.add(new java.lang.ref.WeakReference<Runnable>(listener));
        }
    }

    /** 注销观察者（页面销毁时调，避免回调打到已经关掉的界面上） */
    public static void forget(Runnable listener) {
        if (listener == null) {
            return;
        }
        synchronized (CustomWallpaper.class) {
            for (int i = readyListeners.size() - 1; i >= 0; i--) {
                Runnable item = readyListeners.get(i).get();
                if (item == null || item == listener) {
                    readyListeners.remove(i);
                }
            }
        }
    }

    /**
     * 单飞的后台解码：同一时刻最多一个线程读文件。解码完成后再判断 token——
     * 中途换了图 / 清了壁纸的话，这张旧图直接丢掉，不覆盖新状态。
     */
    private static void requestBitmap(final Context context) {
        final Context app = context.getApplicationContext();
        final int token = ThemeManager.getCustomWallpaperToken(context);
        if (token == 0) {
            return;
        }
        synchronized (CustomWallpaper.class) {
            if (loading || attemptToken == token) {
                return;
            }
            loading = true;
            attemptToken = token;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap decoded = null;
                File file = new File(new File(app.getFilesDir(), DIR), FILE_NAME);
                if (file.exists()) {
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    // 壁纸不透明，565 省一半内存；薄纱盖上去几乎看不出色阶
                    options.inPreferredConfig = Bitmap.Config.RGB_565;
                    try {
                        decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                    } catch (Throwable t) {
                        decoded = null;
                    }
                }
                synchronized (CustomWallpaper.class) {
                    loading = false;
                    if (decoded != null
                            && ThemeManager.getCustomWallpaperToken(app) == token) {
                        cache = decoded;
                        cacheToken = token;
                    } else if (decoded != null) {
                        decoded = null;
                    }
                }
                if (decoded != null) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            notifyReady();
                        }
                    });
                }
            }
        }, "wallpaper-decode").start();
    }

    /** 主线程通知：拷贝一份再回调，回调里可能会注销自己 */
    private static void notifyReady() {
        java.util.List<Runnable> targets = new java.util.ArrayList<Runnable>();
        synchronized (CustomWallpaper.class) {
            for (int i = readyListeners.size() - 1; i >= 0; i--) {
                Runnable item = readyListeners.get(i).get();
                if (item == null) {
                    readyListeners.remove(i);
                } else {
                    targets.add(item);
                }
            }
        }
        for (Runnable target : targets) {
            try {
                target.run();
            } catch (Throwable ignored) {
                // 某个页面恰好正在销毁，跳过它，不影响其它观察者
            }
        }
    }

    // ---------------------------------------------------------------- 导入

    /**
     * 读图 → 临时文件 → 降采样 → EXIF 转正 → 长边限制 → JPEG 存私有目录。
     * 在后台线程调用。
     */
    private static boolean importUri(Context context, Uri uri) {
        File tmp = new File(context.getCacheDir(), "custom_wallpaper_src.tmp");
        Bitmap bitmap = null;
        boolean stored = false;
        InputStream in = null;
        OutputStream out = null;
        try {
            in = context.getContentResolver().openInputStream(uri);
            if (in == null) {
                return false;
            }
            out = new FileOutputStream(tmp);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.close();
            out = null;
            in.close();
            in = null;

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return false;
            }
            int sample = 1;
            while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_SIDE) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            bitmap = BitmapFactory.decodeFile(tmp.getAbsolutePath(), options);
            if (bitmap == null) {
                return false;
            }
            bitmap = orient(tmp.getAbsolutePath(), bitmap);
            bitmap = limit(bitmap, MAX_SIDE);
            stored = store(context, bitmap);
            return stored;
        } catch (Throwable t) {
            return false;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            if (tmp.exists()) {
                tmp.delete();
            }
            if (!stored && bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    /** 按 JPEG 的 EXIF 方向把图转正（竖拍照片大多靠这一下） */
    private static Bitmap orient(String path, Bitmap src) {
        int orientation;
        try {
            orientation = new ExifInterface(path)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
        } catch (Throwable t) {
            return src;
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1, -1);
                break;
            case 5: // TRANSPOSE
                matrix.postRotate(90);
                matrix.postScale(-1, 1);
                break;
            case 7: // TRANSVERSE
                matrix.postRotate(270);
                matrix.postScale(-1, 1);
                break;
            default:
                return src;
        }
        try {
            Bitmap rotated = Bitmap.createBitmap(src, 0, 0,
                    src.getWidth(), src.getHeight(), matrix, true);
            if (rotated != src) {
                src.recycle();
            }
            return rotated;
        } catch (Throwable t) {
            return src;
        }
    }

    private static Bitmap limit(Bitmap src, int maxSide) {
        int width = src.getWidth();
        int height = src.getHeight();
        int side = Math.max(width, height);
        if (side <= maxSide) {
            return src;
        }
        float scale = maxSide / (float) side;
        try {
            Bitmap scaled = Bitmap.createScaledBitmap(src,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
            if (scaled != src) {
                src.recycle();
            }
            return scaled;
        } catch (Throwable t) {
            return src;
        }
    }

    /** 先写 .part 再改名，避免存一半被当成完整壁纸 */
    private static boolean store(Context context, Bitmap bitmap) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return false;
        }
        File dst = new File(dir, FILE_NAME);
        File part = new File(dir, FILE_NAME + ".part");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(part);
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)) {
                return false;
            }
            out.flush();
            out.close();
            out = null;
            if (dst.exists() && !dst.delete()) {
                return false;
            }
            if (!part.renameTo(dst)) {
                return false;
            }
            ThemeManager.setCustomWallpaper(context, true);
            // 刚解码好的这张就是后台线程的产物，直接进缓存，回设置页不用再解一次
            synchronized (CustomWallpaper.class) {
                cache = bitmap;
                cacheToken = ThemeManager.getCustomWallpaperToken(context);
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            closeQuietly(out);
            if (part.exists()) {
                part.delete();
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // 关流失败没什么可做的
        }
    }

    // ---------------------------------------------------------------- 绘制

    /**
     * 壁纸背景：当前主题底色打底，壁纸按透明度 center-crop 叠在上面。
     *
     * <p>透明度不写进图片，而是每次绘制时取偏好：同一张壁纸拖动滑杆即时变化，
     * 深浅色 / 壁纸取色切换也不用重新解码。状态栏透明后，页面根部这块
     * 背景会一直铺到屏幕顶端，状态栏里看到的就是同一张壁纸。</p>
     *
     * <p>壁纸不透明度很高时（用户把滑杆拉到很低），再叠一层很淡的主题底色薄纱：
     * 真机上浅色壁纸会把「分享、粘贴…」这类次要文字、底部说明和空态说明压得看不清。
     * 薄纱只在不透明度超过 35% 后按比例出现、最高 22%，滑杆方向与强度都保持单调，
     * 不会出现「拖到底反而更糊」的跳变。</p>
     */
    private static final class WallpaperDrawable extends Drawable {

        private final Bitmap bitmap;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint base = new Paint();
        private final Paint veil = new Paint();
        private final Matrix matrix = new Matrix();
        /** 薄纱不透明度：0 表示不画（壁纸本来就够淡） */
        private final int veilAlpha;

        WallpaperDrawable(Bitmap bitmap, int baseColor, int wallpaperAlpha) {
            this.bitmap = bitmap;
            base.setColor(baseColor);
            int alpha = Math.max(0, Math.min(255, wallpaperAlpha));
            paint.setAlpha(alpha);
            float strength = alpha / 255f;
            float veilStrength = Math.min(0.22f, Math.max(0f, (strength - 0.35f) * 0.45f));
            veilAlpha = Math.round(veilStrength * 255f);
            veil.setColor((baseColor & 0x00FFFFFF) | (veilAlpha << 24));
        }

        @Override
        public void draw(Canvas canvas) {
            if (bitmap.isRecycled()) {
                return;
            }
            Rect bounds = getBounds();
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            if (bounds.isEmpty() || width <= 0 || height <= 0) {
                return;
            }
            canvas.drawRect(bounds, base);
            float scale = Math.max(bounds.width() / (float) width,
                    bounds.height() / (float) height);
            matrix.reset();
            matrix.setScale(scale, scale);
            matrix.postTranslate(
                    bounds.left + (bounds.width() - width * scale) / 2f,
                    bounds.top + (bounds.height() - height * scale) / 2f);
            canvas.drawBitmap(bitmap, matrix, paint);
            if (veilAlpha > 0) {
                canvas.drawRect(bounds, veil);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
