package com.touken.vdtest;

import android.content.Context;

/**
 * 崩溃记录：万一闪退，把堆栈写到 App 私有目录，下次打开时打进日志。
 * 这样不用连电脑也能知道崩在哪一行。
 */
public class Crash {

    public static void install(final Context ctx) {
        final Context c = ctx.getApplicationContext();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.File f = new java.io.File(c.getFilesDir(), "crash.txt");
                    java.io.FileWriter w = new java.io.FileWriter(f, false);
                    w.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)
                            .format(new java.util.Date()) + " 线程 " + t.getName() + "\n");
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    w.write(sw.toString());
                    w.close();
                    /* 再写一份到 AutoTR/ 下，用户不连电脑、用文件管理也能看到它 */
                    try {
                        java.io.File ext = new java.io.File(VdCore.OUT_DIR, "崩溃记录.txt");
                        java.io.FileWriter w2 = new java.io.FileWriter(ext, false);
                        w2.write(sw.toString());
                        w2.close();
                    } catch (Throwable ignored) {}
                } catch (Throwable ignored) {}
                try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) {}
                System.exit(10);
            }
        });
    }

    /** 当场写一份堆栈出去（界面建不起来时用），内部目录 + AutoTR/ 各一份 */
    public static void dump(Context ctx, Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            String s = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)
                    .format(new java.util.Date()) + "\n" + sw;
            java.io.FileWriter w = new java.io.FileWriter(
                    new java.io.File(ctx.getFilesDir(), "crash.txt"), false);
            w.write(s);
            w.close();
            java.io.FileWriter w2 = new java.io.FileWriter(
                    new java.io.File(VdCore.OUT_DIR, "崩溃记录.txt"), false);
            w2.write(s);
            w2.close();
        } catch (Throwable ignored) {}
    }

    /** 上次崩过就把栈打到日志里，然后清掉，避免每次都刷 */
    public static void reportLast(Context ctx) {
        try {
            java.io.File f = new java.io.File(ctx.getFilesDir(), "crash.txt");
            if (!f.exists()) return;
            long n = f.length();
            byte[] b = new byte[(int) n];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int r = in.read(b);
            in.close();
            String s = r > 0 ? new String(b, 0, r, "UTF-8") : "";
            VdService.logS("===== 上次闪退记录（给我看这个就行）=====");
            for (String line : s.split("\n")) if (line.trim().length() > 0) VdService.logS("  " + line.trim());
            VdService.logS("===== 闪退记录结束 =====");
            try {
                java.io.File ext = new java.io.File(VdCore.OUT_DIR, "上次崩溃.txt");
                java.io.FileWriter w = new java.io.FileWriter(ext, false);
                w.write(s);
                w.close();
            } catch (Throwable ignored) {}
            f.delete();
        } catch (Throwable ignored) {}
    }
}
