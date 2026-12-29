package com.takegai.fastcode.screen;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;

/**
 * 借 Shizuku 的 shell 身份执行命令。
 *
 * <p>Shizuku 的 binder 是 {@code moe.shizuku.server.IShizukuService}，它的
 * {@code newProcess} 能跑一条 shell 命令，身份是 shell（uid 2000）——这正是截屏需要的。</p>
 *
 * <p>为什么用反射取 service：{@code Shizuku.requireService()} 是 {@code protected static}，
 * 不同包只能反射拿。它内部会处理好 binder 包装（Sui / 老版本），比自己 asInterface 稳。</p>
 *
 * <p>这个类单独放：Shizuku 库要 API 24 才对齐，放在独立类里，
 * 21~23 的老机器只要不选这个模式就永远不会加载它。</p>
 */
public final class ShizukuShell {

    private ShizukuShell() {
    }

    /*
     * 反射拿到的方法缓存下来。
     *
     * 以前每次判定可用性都做一遍 Class.forName + getMethod：没装 Shizuku 时
     * Class.forName 丢的是 ClassNotFoundException，构造异常 + 展开栈要一两毫秒，
     * 而设置页一次要判三条路。缓存之后这两步只在第一次付钱。
     */

    private static boolean loaded;
    private static Method methodPing;
    private static Method methodCheck;

    private static void loadIfNeeded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            Class<?> cls = Class.forName("rikka.shizuku.Shizuku");
            methodPing = cls.getMethod("pingBinder");
            methodCheck = cls.getMethod("checkSelfPermission");
        } catch (Throwable ignored) {
            // 没装 Shizuku：两个方法保持 null，下面直接判 false
        }
    }

    /** Shizuku 服务在不在、能不能连 */
    public static boolean available() {
        loadIfNeeded();
        if (methodPing == null) {
            return false;
        }
        try {
            Object alive = methodPing.invoke(null);
            return Boolean.TRUE.equals(alive);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 有没有拿到 Shizuku 的授权（没授权时要调 requestPermission 弹一次） */
    public static boolean permitted() {
        loadIfNeeded();
        if (methodCheck == null) {
            return false;
        }
        try {
            Object ok = methodCheck.invoke(null);
            // 签名在 13.x 改过：老版本返回 boolean，新版本返回 int
            // （PackageManager.PERMISSION_GRANTED = 0）。以前只认 Boolean，
            // 新版本上永远判成「没授权」——明明 Shizuku 里已经给了权限，
            // 软件这边却一直显示待授权，用户自然觉得「识别不到 Shizuku」。
            if (ok instanceof Boolean) {
                return ((Boolean) ok).booleanValue();
            }
            if (ok instanceof Integer) {
                return ((Integer) ok).intValue() == android.content.pm.PackageManager.PERMISSION_GRANTED;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 弹 Shizuku 的授权对话框 */
    public static void request() {
        try {
            Class<?> cls = Class.forName("rikka.shizuku.Shizuku");
            Method req = cls.getMethod("requestPermission", int.class);
            req.invoke(null, 0);
        } catch (Throwable ignored) {
            // 弹不出来就只能等用户自己在 Shizuku 里给
        }
    }

    /**
     * 跑一条命令并返回 stdout 文本（读查询类命令用，比如 content query）。
     * 输出由调用方重定向到应用私有目录的文件，避免管道被 shell 进程堵住。
     *
     * <p>这里不能再自己拼 {@code " > " + outFile}——调用方脚本末尾是 chmod，
     * 多出来的重定向会把文件截断成 0 字节。命令末尾请用 {@code exit $?}
     * 把真实退出码带出来。</p>
     */
    public static String execForOutput(String command, java.io.File outFile) {
        // 删除必须放在最外层 finally：执行失败、结果超大等提前返回路径以前
        // 根本走不到里面那段 finally，临时文件会一直留在私有目录里堆积。
        try {
            int code = exec(command);
            if (code != 0 || !outFile.exists() || outFile.length() > 1024 * 1024) {
                return null;
            }
            java.io.FileInputStream in = null;
            try {
                in = new java.io.FileInputStream(outFile);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                return bos.toString("UTF-8");
            } catch (Throwable t) {
                android.util.Log.w("FastCodeScreen", "shizuku read output failed", t);
                return null;
            } finally {
                try { if (in != null) in.close(); } catch (Throwable ignored) {}
            }
        } finally {
            if (outFile.exists()) {
                outFile.delete();
            }
        }
    }

    /**
     * 跑一条命令，等它结束。
     *
     * @return 退出码；拿不到进程或抛异常时返回 -1
     */
    public static int exec(String command) {
        ParcelFileDescriptor out = null;
        ParcelFileDescriptor err = null;
        try {
            moe.shizuku.server.IShizukuService service = service();
            if (service == null) {
                return -1;
            }
            String[] cmd = new String[]{"sh", "-c", command};
            moe.shizuku.server.IRemoteProcess process = service.newProcess(cmd, null, null);
            if (process == null) {
                return -1;
            }
            // 必须「边跑边排空」：先 waitFor 再 drain 时，只要远端输出超过管道缓冲
            // （约 64KB），子进程就卡在 write 上永不退出，waitFor 永远不返回——
            // 短信轮询线程或识别线程就此永久卡死。两条管道各起一个线程读到 EOF。
            out = process.getInputStream();
            err = process.getErrorStream();
            final ParcelFileDescriptor fOut = out;
            final ParcelFileDescriptor fErr = err;
            Thread tOut = startDrain(fOut);
            Thread tErr = startDrain(fErr);
            int code = process.waitFor();
            // waitFor 返回说明进程已退出，排空线程读到 EOF 会自行结束，等它们收尾即可
            joinQuietly(tOut);
            joinQuietly(tErr);
            return code;
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "shizuku exec failed: " + command, t);
            return -1;
        } finally {
            closeQuietly(out);
            closeQuietly(err);
        }
    }

    private static moe.shizuku.server.IShizukuService service() {
        try {
            Class<?> cls = Class.forName("rikka.shizuku.Shizuku");
            Method require = cls.getDeclaredMethod("requireService");
            require.setAccessible(true);
            Object raw = require.invoke(null);
            if (raw instanceof moe.shizuku.server.IShizukuService) {
                return (moe.shizuku.server.IShizukuService) raw;
            }
            // 某些版本返回的是裸 binder
            if (raw instanceof IBinder) {
                return moe.shizuku.server.IShizukuService.Stub.asInterface((IBinder) raw);
            }
            return null;
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "shizuku service unavailable", t);
            return null;
        }
    }

    /** 起一条守护线程把管道读到 EOF：内容不要，只是别让对端写满卡死 */
    private static Thread startDrain(final ParcelFileDescriptor pfd) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                drain(pfd);
            }
        }, "shizuku-drain");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** 把管道读干净，直到 EOF。不能设读取次数上限：超限就等于没读干净 */
    private static void drain(ParcelFileDescriptor pfd) {
        if (pfd == null) {
            return;
        }
        InputStream in = null;
        try {
            in = new FileInputStream(pfd.getFileDescriptor());
            byte[] buf = new byte[4096];
            while (in.read(buf) > 0) {
                // 内容不需要，读掉就行
            }
        } catch (Throwable ignored) {
            // 读不动（进程已关、fd 已失效）就退出，正常退出路径
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
                // 同上
            }
        }
    }

    private static void joinQuietly(Thread t) {
        if (t == null) {
            return;
        }
        try {
            // 有上限，防止极端 ROM 下管道一直不关把调用线程拖住
            t.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try {
                pfd.close();
            } catch (IOException ignored) {
                // 已经关了
            }
        }
    }

    /** 服务端给的路径下能不能读到这个文件（截屏写成功了一半的判据） */
    static boolean looksWritten(File file) {
        return file != null && file.exists() && file.length() > 0;
    }
}
