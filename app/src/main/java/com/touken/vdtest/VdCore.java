package com.touken.vdtest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;

import rikka.shizuku.Shizuku;

/**
 * 虚拟屏测试核心（v0.1）
 * 目标只做三件事：建一块固定尺寸的虚拟屏 → 把刀剑乱舞启动到这块屏上 → 截一张图存盘。
 * 不点任何按钮，不碰刷图逻辑。
 */
public class VdCore {

    public static final String GAME_PKG = "com.dmm.games.touken";

    /* 测试产物统一放这里（内部存储根目录，和 Download 同级） */
    public static volatile String OUT_DIR = "/storage/emulated/0/AutoTR";
    public static final String SUB_LOG = "log";
    public static final String SUB_SHOT = "shot";

    /** 从设置里读存储目录（默认 /storage/emulated/0/AutoTR） */
    public static void initOutDir(android.content.Context c) {
        try {
            String s = c.getSharedPreferences("vd_pref", 0).getString("out_dir", "");
            if (s == null || s.trim().isEmpty()) s = "/storage/emulated/0/AutoTR";
            /* 老版本存的是 Troslist，按新命名自动搬到 AutoTR */
            if (s.trim().equals("/storage/emulated/0/Troslist")) s = "/storage/emulated/0/AutoTR";
            OUT_DIR = s.trim();
        } catch (Throwable ignored) {}
    }

    public static String logDir() { return OUT_DIR + "/" + SUB_LOG; }
    public static String shotDir() { return OUT_DIR + "/" + SUB_SHOT; }

    /* 基准档：与实机 2772x1280、density 512 一致（比例 2.1656:1，锁定） */
    public static final int BASE_W = 2772;
    public static final int BASE_H = 1280;
    public static final int BASE_DPI = 512;

    /* 16:9 档：游戏自己被限制在 16:9 内容区，直接用这个尺寸就没黑边 */
    public static final int W169 = 2272;
    public static final int H169 = 1280;

    public interface Log {
        void line(String s);
    }

    private final Context act;
    private final Log log;

    private VirtualDisplay vd;
    private ImageReader reader;
    private int displayId = -1;

    /* 画面预览：把虚拟屏的帧实时画到 App 界面上 */
    public interface Preview { void frame(Bitmap bmp); }
    private Preview preview;
    private int previewDiv = 3;
    private Object previewOwner;
    private volatile Bitmap lastFrame;
    private long lastFrameAt = 0;
    private int frameCount = 0;
    private int curW = BASE_W, curH = BASE_H;

    public void setPreview(Preview p) { setPreview(p, null); }

    /** 带归属的预览监听：只有归属者本人才能清掉，防止「远程页退出」把控制台的预览一起清空 */
    public void setPreview(Preview p, Object owner) {
        this.preview = p;
        this.previewOwner = owner;
    }

    public void clearPreview(Object owner) {
        if (previewOwner == owner) { preview = null; previewOwner = null; }
    }

    /** 预览/远程页拿到的帧是原图的 1/N；2 = 半分辨率（远程操作页用），3 = 1/3（控制台小预览） */
    public void setPreviewDiv(int d) { this.previewDiv = Math.max(1, d); }

    /** 最近一帧（给截图用） */
    public Bitmap lastFrame() { return lastFrame; }

    public VdCore(Context a, Log l) {
        this.act = a;
        this.log = l;
    }

    private void L(String s) {
        if (log != null) log.line(s);
    }

    /* 状态没变就不重复打日志（界面每秒刷一次状态，不然日志会被刷爆） */
    private String lastShizukuMsg = null;

    private void LS(String s) {
        if (s == null || s.equals(lastShizukuMsg)) return;
        lastShizukuMsg = s;
        L(s);
    }

    /** Shizuku 是否已授权 */
    public boolean shizukuReady() {
        try {
            if (!Shizuku.pingBinder()) {
                LS("Shizuku：没连上（服务没启动，或 App 没被授权）");
                return false;
            }
            if (Shizuku.isPreV11()) {
                LS("Shizuku：版本太老（pre-v11），不支持");
                return false;
            }
            boolean ok = Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED;
            LS("Shizuku：已连接，授权=" + (ok ? "是" : "否"));
            return ok;
        } catch (Throwable t) {
            L("Shizuku 检查出错：" + t);
            return false;
        }
    }

    /** 用 shell 身份跑一条命令，返回 stdout+stderr */
    public String sh(String cmd) {
        Process p = null;
        try {
            /* Shizuku.newProcess 是 private，只能反射调 */
            java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            p = (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
            if (p == null) return "没拿到进程（Shizuku 拒绝）";
            String out = readAll(p.getInputStream());
            String err = readAll(p.getErrorStream());
            int code = p.waitFor();
            String s = (out == null ? "" : out.trim());
            String e = (err == null ? "" : err.trim());
            if (!e.isEmpty()) s = s + (s.isEmpty() ? "" : " | ") + "ERR:" + e;
            return "[" + code + "] " + s;
        } catch (Throwable t) {
            return "命令执行失败：" + t;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    /** 建虚拟屏。返回 true 表示拿到 displayId */
    public boolean createDisplay() { return createDisplay(BASE_W, BASE_H, BASE_DPI); }

    public boolean createDisplay(int w, int h, int dpi) {
        try {
            release();
            this.curW = w; this.curH = h;
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            Surface surface = reader.getSurface();
            lastFrame = null;
            frameCount = 0;
            reader.setOnImageAvailableListener(r -> onFrame(r), new Handler(Looper.getMainLooper()));

            DisplayManager dm = (DisplayManager) act.getSystemService(Context.DISPLAY_SERVICE);
            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
            vd = dm.createVirtualDisplay("touken-vd", w, h, dpi, surface, flags, null, null);

            if (vd == null) {
                L("createVirtualDisplay 返回 null（系统拒绝了）");
                return false;
            }
            displayId = vd.getDisplay().getDisplayId();
            L("虚拟屏已建：id=" + displayId + "，尺寸 " + w + "x" + h + "，dpi " + dpi
                    + "，旋转 " + vd.getDisplay().getRotation());
            verifyDisplay();
            return true;
        } catch (Throwable t) {
            L("建虚拟屏失败：" + t);
            L("  （如果是 SecurityException / 权限不足，说明普通 App 建屏被系统挡了，"
                    + "这一步就得换成 shell 身份建屏的方案）");
            return false;
        }
    }

    /** 虚拟屏来了一帧：限速解码、缩放后交给界面预览 */
    private void onFrame(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = System.currentTimeMillis();
            if (now - lastFrameAt < 200) { return; }   /* 5 fps 足够看 */
            lastFrameAt = now;
            Bitmap full = toBitmap(img);
            if (full == null) return;
            frameCount++;

            /* 预览用 1/3 尺寸，省内存；截图仍用原始帧 */
            int div = previewDiv;
            int pw = Math.max(1, curW / div), ph = Math.max(1, curH / div);
            Bitmap small = Bitmap.createScaledBitmap(full, pw, ph, true);
            if (lastFrame != null && !lastFrame.isRecycled() && lastFrame != full) lastFrame.recycle();
            lastFrame = full;
            if (preview != null) preview.frame(small);
            else small.recycle();
        } catch (Throwable ignored) {
        } finally {
            if (img != null) try { img.close(); } catch (Throwable ignored) {}
        }
    }

    private Bitmap toBitmap(Image img) {
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPad = rowStride - pixelStride * curW;
            int w = curW + rowPad / pixelStride;
            Bitmap bmp = Bitmap.createBitmap(w, curH, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buf);
            if (w == curW) return bmp;
            Bitmap cut = Bitmap.createBitmap(bmp, 0, 0, curW, curH);
            bmp.recycle();
            return cut;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把游戏启动到我们这块屏上 */
    public boolean launchGame() {
        if (displayId < 0) { L("还没建屏，先建屏"); return false; }

        /* resolve-activity 的输出里，组件名在最后一行（"包名/Activity"），逐行找 */
        String resolved = sh("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + GAME_PKG);
        L("解析游戏入口：" + oneLine0(resolved));
        String component = pickComponent(resolved);
        if (component.isEmpty()) {
            L("没解析出 Activity，先直接拉一次看游戏能不能起（会落到主屏）");
            L("monkey：" + oneLine0(sh("monkey -p " + GAME_PKG + " -c android.intent.category.LAUNCHER 1")));
            return false;
        }
        L("游戏入口 = " + component);

        /* 让系统别把游戏当后台应用冻结/降级：白名单 + active 桶 + 允许后台 + 解冻 */
        L("保活设置：");
        L("  白名单 → " + oneLine0(sh("cmd deviceidle whitelist +" + GAME_PKG)));
        L("  active桶 → " + oneLine0(sh("am set-standby-bucket " + GAME_PKG + " active")));
        L("  允许后台 → " + oneLine0(sh("cmd appops set " + GAME_PKG + " RUN_IN_BACKGROUND allow")));
        L("  允许任意后台 → " + oneLine0(sh("cmd appops set " + GAME_PKG + " RUN_ANY_IN_BACKGROUND allow")));
        L("  解冻 → " + oneLine0(sh("am set-inactive " + GAME_PKG + " false")));
        L("  本App白名单 → " + oneLine0(sh("cmd deviceidle whitelist +com.touken.vdtest")));

        /* 先把已经在主屏跑着的那份停掉，否则 am start 只会把旧任务拉到前台，不会进虚拟屏 */
        L("先停掉旧进程：" + oneLine0(sh("am force-stop " + GAME_PKG)));
        try { Thread.sleep(1200); } catch (Throwable ignored) {}

        /* --activity-new-task 不是合法参数，新任务要用 -f 0x10000000（FLAG_ACTIVITY_NEW_TASK） */
        String r1 = sh("am start --display " + displayId + " -f 0x10000000 -n " + component);
        L("am start --display " + displayId + " → " + oneLine0(r1));
        if (!r1.startsWith("[0]")) {
            L("换 cmd activity start-activity 再来一次");
            r1 = sh("cmd activity start-activity --display " + displayId + " -f 0x10000000 -n " + component);
            L("start-activity → " + oneLine0(r1));
        }
        try { Thread.sleep(2500); } catch (Throwable ignored) {}

        L("前台/显示核对：" + oneLine0(sh(
                "dumpsys activity activities | grep -E 'ResumedActivity|topResumedActivity|mDisplayId' | head -8")));
        L("屏幕列表：" + oneLine0(sh(
                "dumpsys display | grep -E 'DisplayDeviceInfo|mDisplayId=' | head -12")));

        boolean ok = r1.contains("[0]") || r1.contains("Starting:");
        if (!ok) L("am start 没成功（返回码不是 0），这一步就得换 VDM（虚拟设备）那档");
        return ok;
    }

    /** 从 shell 输出里找出 "包/Activity" 那一行 */
    private static String pickComponent(String out) {
        if (out == null) return "";
        String hit = "";
        for (String raw : out.split("\n")) {
            String t = raw.trim();
            if (t.startsWith("[") && t.indexOf("]") > 0) t = t.substring(t.indexOf("]") + 1).trim();
            if (t.contains("/") && t.startsWith(GAME_PKG)) hit = t;
        }
        return hit;
    }

    public static String oneLine(String s0) { return oneLine0(s0); }

    /** 多行输出压成一行，日志好读 */
    private static String oneLine0(String s) {
        if (s == null) return "";
        String t = s.replace("\r", "").replace("\n", " ⏎ ").trim();
        while (t.contains("  ")) t = t.replace("  ", " ");
        if (t.length() > 300) t = t.substring(0, 300) + " …";
        return t;
    }

    /** 截我们这块屏的一张图 */
    public File capture(String name) {
        if (reader == null) { L("还没建屏，没法截图"); return null; }
        try {
            Bitmap out = lastFrame;
            if (out == null || out.isRecycled()) {
                long deadline = System.currentTimeMillis() + 6000;
                while (System.currentTimeMillis() < deadline && (out == null || out.isRecycled())) {
                    Thread.sleep(150);
                    out = lastFrame;
                }
            }
            if (out == null || out.isRecycled()) {
                L("6 秒内没拿到任何一帧（这块屏上没有任何画面在画 → 游戏没起来，或渲染没到这块屏）");
                return null;
            }
            out = out.copy(Bitmap.Config.ARGB_8888, false);

            File dir = act.getExternalFilesDir(null);
            if (dir == null) dir = act.getFilesDir();
            File f = new File(dir, name);
            FileOutputStream fo = new FileOutputStream(f);
            out.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();

            /* 顺手算一下平均亮度：全黑说明这块屏没内容 */
            int sum = 0, cnt = 0;
            int stepX = Math.max(1, curW / 40), stepY = Math.max(1, curH / 24);
            for (int y = 0; y < curH; y += stepY) {
                for (int x = 0; x < curW; x += stepX) {
                    int c = out.getPixel(x, y);
                    sum += ((c >> 16 & 0xFF) + (c >> 8 & 0xFF) + (c & 0xFF)) / 3;
                    cnt++;
                }
            }
            String area = measureContent(out);
            out.recycle();
            L("  画面分布：" + area);
            L("已截图 → " + publish(f, SUB_SHOT, name) + "（" + f.length() / 1024 + " KB，平均亮度 "
                    + (cnt > 0 ? sum / cnt : -1) + "，<8 基本就是全黑）");
            return f;
        } catch (Throwable t) {
            L("截图失败：" + t);
            return null;
        }
    }

    /** 量左右黑边：返回内容区范围，用来判断游戏有没有被系统塞成 16:9 */
    private String measureContent(Bitmap bmp) {
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            int first = -1, last = -1;
            for (int x = 0; x < w; x++) {
                long sum = 0;
                for (int y = 0; y < h; y += 32) {
                    int c = bmp.getPixel(x, y);
                    sum += ((c >> 16 & 0xFF) + (c >> 8 & 0xFF) + (c & 0xFF)) / 3;
                }
                int avg = (int) (sum / ((h + 31) / 32));
                if (avg > 24) { if (first < 0) first = x; last = x; }
            }
            if (first <= 0 && last >= w - 1) return "铺满整屏（无左右黑边）✔";
            int lw = Math.max(0, first), rw = Math.max(0, w - 1 - last);
            int cw = last - first + 1;
            return "内容区 x=" + first + "~" + last + "（宽 " + cw + "，" + String.format(java.util.Locale.US, "%.3f", cw * 1.0 / h)
                    + "），左右黑边 " + lw + " / " + rw + " px";
        } catch (Throwable t) {
            return "量黑边失败：" + t;
        }
    }

    /** 试一次触摸注入（v0.1 只是验证「能不能往这块屏里点」） */
    public void testTap(int x, int y) {
        if (displayId < 0) { L("还没建屏"); return; }
        L("试注入一次触摸到 display " + displayId + "：" + sh("input -d " + displayId + " tap " + x + " " + y));
    }

    /**
     * 把 APK 内置的流程表导出成 内部存储/刀剑新版脚本/流程.txt（已存在就不覆盖，免得冲掉用户改过的）。
     * 这样这个文件能直接看见、能改，改完重启自动驾驶就生效。
     */
    public String exportFlowIfMissing(android.content.Context ctx) {
        final String dst = OUT_DIR + "/流程.txt";
        if (!shizukuReady()) return "流程.txt 导出跳过：Shizuku 未授权";
        try {
            String r = sh("[ -f \"" + dst + "\" ] && echo HAVE || echo MISS");
            boolean have = r != null && r.contains("HAVE");
            if (have) {
                /* 已经导出过：看头部版本标记。旧版里 決定/部隊選択 是写死的坐标，
                   不会跟着「作战目标」走 —— 备份一份再覆盖，否则界面上选了也白选 */
                String head = sh("head -c 300 '" + dst + "'");
                if (head != null && head.contains("#ver:3"))
                    return "流程.txt 已是新版（#ver:3），没动它 → " + dst;
                String bak = "流程_旧版_" + new java.text.SimpleDateFormat("MMdd_HHmmss_SSS", java.util.Locale.US)
                        .format(new java.util.Date()) + ".txt";
                sh("cp '" + dst + "' '" + OUT_DIR + "/" + bak + "' 2>/dev/null");
                L("流程.txt 是旧版（没有 #ver:3 标记）→ 已备份成 " + bak
                        + "，换成本次的新版：決定 / 部隊選択 改成跟着「作战目标」里选的时代和地图走");
            }
            /* 必须放外部私有目录（Android/data/<包名>/files）：shell 能读到；放 filesDir 会 Permission denied */
            java.io.File tmp = new java.io.File(act.getExternalFilesDir(null), "流程_export.txt");
            try (java.io.InputStream in = ctx.getAssets().open("flow.txt");
                 java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            String w = publish(tmp, "流程.txt");
            L("已导出内置流程表 → " + w + "（#ver:3）");
            return "已生成 流程.txt → " + dst;
        } catch (Throwable t) {
            return "导出 流程.txt 失败：" + t;
        }
    }

    /**
     * 每次打开 App 时把输出目录【整个清空】，只留下三样还活着的东西：
     *   模板/           —— 识别用的模板图，删了就没法认画面
     *   流程.txt        —— 流程配置，不是日志
     *   模板底图/       —— 空目录本身留着，方便下次直接存
     * 其余（日志、截图、自动底图、手动底图、任何临时文件）全删，App 跑起来会自己重建。
     */
    public String cleanOutput() {
        if (!shizukuReady()) return "自动清理跳过：Shizuku 未授权";
        try {
            String cmd = "D='" + OUT_DIR + "'; "
                    + "mkdir -p \"$D/log\" \"$D/shot\"; "
                    + "n=$(ls -1A \"$D/log\" 2>/dev/null | wc -l); "
                    + "m=$(ls -1A \"$D/shot\" 2>/dev/null | wc -l); "
                    + "sz=$(du -sk \"$D/log\" \"$D/shot\" 2>/dev/null | awk '{s+=$1} END{print s+0}'); "
                    + "rm -rf \"$D/log\"/* \"$D/shot\"/* 2>/dev/null; "
                    + "echo \"CLEANED:$n:$m:$sz\"";
            String r = sh(cmd);
            if (r == null) return "自动清理失败：没有输出";
            int i = r.indexOf("CLEANED:");
            if (i < 0) return "自动清理失败：" + oneLine0(r);
            String[] v = r.substring(i + 8).trim().split(":");
            int n = parseInt(v.length > 0 ? v[0] : "0");
            int m = parseInt(v.length > 1 ? v[1] : "0");
            int kb = parseInt(v.length > 2 ? v[2] : "0");
            if (n == 0 && m == 0) return "自动清理：log/ 和 shot/ 已经是空的";
            return "自动清理完成：日志 " + n + " 个、截图 " + m + " 张，共 " + kb + " KB"
                    + "（目录与配置都保留）";
        } catch (Throwable t) {
            return "自动清理出错：" + t;
        }
    }

    /** 设置页显示用：日志几个、截图几张、共多大 */
    public String cacheStat() {
        if (!shizukuReady()) return "Shizuku 未连接";
        try {
            String cmd = "D='" + OUT_DIR + "'; "
                    + "n=$(ls -1A \"$D/log\" 2>/dev/null | wc -l); "
                    + "m=$(ls -1A \"$D/shot\" 2>/dev/null | wc -l); "
                    + "sz=$(du -sk \"$D/log\" \"$D/shot\" 2>/dev/null | awk '{s+=$1} END{print s+0}'); "
                    + "echo \"STAT:$n:$m:$sz\"";
            String r = sh(cmd);
            if (r == null) return "读取失败";
            int i = r.indexOf("STAT:");
            if (i < 0) return "读取失败";
            String[] v = r.substring(i + 5).trim().split(":");
            int n = parseInt(v.length > 0 ? v[0] : "0");
            int m = parseInt(v.length > 1 ? v[1] : "0");
            int kb = parseInt(v.length > 2 ? v[2] : "0");
            String sz = kb >= 1024 ? String.format(java.util.Locale.US, "%.1f MB", kb / 1024f) : (kb + " KB");
            return "日志 " + n + " 个 · 截图 " + m + " 张 · " + sz;
        } catch (Throwable t) {
            return "读取失败：" + t;
        }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return 0; }
    }

    /** 把 App 私有目录里的文件复制到 /storage/emulated/0/刀剑新版脚本/<name>（用 shell 身份写，不需要存储权限） */
    public String publish(File src, String name) { return publish(src, null, name); }

    public String publish(File src, String sub, String name) {
        if (src == null || !src.exists()) return "源文件不存在";
        try {
            final String dir = (sub == null || sub.isEmpty()) ? OUT_DIR : OUT_DIR + "/" + sub;
            sh("mkdir -p \"" + dir + "\"");
            String r = sh("cp -f \"" + src.getAbsolutePath() + "\" \"" + dir + "/" + name + "\"");
            if (r.startsWith("[0]")) return "已写入 " + dir + "/" + name;
            /* 兜底：shell 复制失败就退回 MediaStore 写 Download */
            byte[] data = readFile(src);
            return "复制失败(" + oneLine0(r) + ")，改存 Download：" + saveToDownload(name,
                    name.endsWith(".png") ? "image/png" : "text/plain", data);
        } catch (Throwable t) {
            return "写入失败：" + t;
        }
    }

    /** 用 MediaStore 把字节写到 内部存储/Download/<name>，重名覆盖 */
    public String saveToDownload(String name, String mime, byte[] data) {
        try {
            android.content.ContentResolver cr = act.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            try {
                cr.delete(col, android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{name});
            } catch (Throwable ignored) {}
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            android.net.Uri u = cr.insert(col, v);
            if (u == null) return "写入Download失败：insert 返回 null";
            java.io.OutputStream os = cr.openOutputStream(u);
            os.write(data);
            os.flush();
            os.close();
            return "已保存（" + data.length / 1024 + " KB）";
        } catch (Throwable t) {
            return "写入Download失败：" + t;
        }
    }

    private static byte[] readFile(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toByteArray();
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    /** 看门狗用：把游戏唤回来（先唤醒屏幕，再把游戏拉回虚拟屏前台） */
    public String revive() {
        if (displayId < 0) return "没建屏";
        StringBuilder sb = new StringBuilder();
        sb.append("唤醒=").append(oneLine0(sh("input keyevent KEYCODE_WAKEUP")));
        sb.append(" 拉起=").append(oneLine0(sh("am start --display " + displayId
                + " -f 0x10000000 -n " + GAME_PKG + "/com.google.firebase.MessagingUnityPlayerActivity")));
        return sb.toString();
    }

    /** 打开「强制可调整大小」再重开游戏，看能不能让游戏铺满虚拟屏而不是被塞进 16:9 */
    public void forceFillRetry() {
        if (displayId < 0) { L("先建屏"); return; }
        L("打开宽松模式：" + oneLine0(sh("settings put global force_resizable_activities 1")));
        L("当前值 force_resizable_activities=" + oneLine0(sh("settings get global force_resizable_activities")));
        launchGame();
        try { Thread.sleep(7000); } catch (Throwable ignored) {}
        capture("虚拟屏截图.png");
    }

    public int getDisplayId() { return displayId; }

    public int frameCount() { return frameCount; }

    public int curWidth() { return curW; }

    public int curHeight() { return curH; }

    /** 建屏后自检：方向必须是 0（横屏自然方向），尺寸必须等于我们要求的，否则画面和坐标都会错位 */
    public void verifyDisplay() {
        try {
            DisplayManager dm = (DisplayManager) act.getSystemService(Context.DISPLAY_SERVICE);
            android.view.Display d = dm.getDisplay(displayId);
            if (d == null) { L("自检：拿不到 display " + displayId); return; }
            int rot = d.getRotation();
            android.graphics.Point p = new android.graphics.Point();
            d.getRealSize(p);
            String ok = (rot == 0 && p.x == curW && p.y == curH) ? "✔" : "✘";
            L("方向自检 " + ok + "：rotation=" + rot + "（要求 0=横屏自然方向），实际 "
                    + p.x + "x" + p.y + "（要求 " + curW + "x" + curH + "）");
            if (rot != 0) L("  ⚠ 虚拟屏被旋转了，画面会上下/左右颠倒，点击坐标会镜像——先别跑脚本，把这行发我");
            if (p.x != curW || p.y != curH) L("  ⚠ 实际尺寸和要求不一致，模板和坐标都会偏");
        } catch (Throwable t) {
            L("方向自检失败：" + t);
        }
    }

    /** 把当前整帧存到「模板底图」目录（先写 App 自己目录，再用 shell 拷过去绕开分区存储限制） */
    public File saveBase() {
        Bitmap b = snapshot();
        if (b == null) { L("还没拿到帧，先确认游戏画面在虚拟屏上"); return null; }
        File tmp = null;
        try {
            File appDir = act.getExternalFilesDir(null);
            if (appDir == null) appDir = act.getFilesDir();

            /* 编号：问 shell 目录里已经有几张，避免覆盖 */
            String ls = oneLine0(sh("ls " + Matcher.BASE_DIR + " 2>/dev/null"));
            int n = 1;
            while (ls.contains(String.format(java.util.Locale.US, "底图_%02d.png", n)) && n < 200) n++;
            String name = String.format(java.util.Locale.US, "底图_%02d.png", n);

            tmp = new File(appDir, name);
            FileOutputStream fo = new FileOutputStream(tmp);
            b.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();

            String cp = oneLine0(sh("mkdir -p '" + Matcher.BASE_DIR + "' && cp -f '" + tmp.getAbsolutePath()
                    + "' '" + Matcher.BASE_DIR + "/" + name + "'"));
            long size = tmp.length() / 1024;
            if (cp.contains("denied") || cp.contains("No such")) {
                L("底图写外部目录被拒，改放到 App 目录：" + tmp.getAbsolutePath());
            } else {
                L("底图已存 → " + Matcher.BASE_DIR + "/" + name + "（" + size + " KB，帧 "
                        + b.getWidth() + "x" + b.getHeight() + "）");
            }
            publish(tmp, name);
            return tmp;
        } catch (Throwable t) {
            L("存底图失败：" + t + (tmp != null ? "（临时文件：" + tmp.getAbsolutePath() + "）" : ""));
            return null;
        } finally {
            b.recycle();
        }
    }

    /** 自动驾驶用：把一帧按指定文件名存到「模板底图」目录，返回结果描述 */
    public String saveFrame(Bitmap b, String name) {
        if (b == null) return "没有帧";
        try {
            File appDir = act.getExternalFilesDir(null);
            if (appDir == null) appDir = act.getFilesDir();
            File tmp = new File(appDir, name);
            FileOutputStream fo = new FileOutputStream(tmp);
            b.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();
            String cp = oneLine0(sh("mkdir -p '" + Matcher.BASE_DIR + "' && cp -f '" + tmp.getAbsolutePath()
                    + "' '" + Matcher.BASE_DIR + "/" + name + "'"));
            if (cp.contains("denied") || cp.contains("No such"))
                return "存到 App 目录：" + tmp.getAbsolutePath();
            return Matcher.BASE_DIR + "/" + name;
        } catch (Throwable t) {
            return "存图失败：" + t;
        }
    }

    /** 把用户放进模板目录的图同步到 App 自己能读的目录（分区存储下直接读 /sdcard 会被拒） */
    public File syncTemplates() {
        File dir = new File(act.getExternalFilesDir(null), "模板");
        if (!dir.isDirectory()) dir.mkdirs();
        try {
            String r = oneLine0(sh("mkdir -p '" + dir.getAbsolutePath() + "' && cp -f " + Matcher.TPL_DIR
                    + "/* '" + dir.getAbsolutePath() + "/' 2>/dev/null"));
            if (!r.contains("denied") && !r.isEmpty()) { /* 正常情况无输出 */ }
        } catch (Throwable ignored) {}
        return dir;
    }

    /** 拿一份当前帧的副本（给 /shot 用） */
    public Bitmap snapshot() {
        Bitmap b = lastFrame;
        if (b == null || b.isRecycled()) return null;
        try { return b.copy(Bitmap.Config.ARGB_8888, false); } catch (Throwable t) { return null; }
    }

    /** 往虚拟屏注入一次点击（x/y 按当前虚拟屏像素），结果与耗时都打进日志，方便判断注入有没有生效 */
    public String tapAt(int x, int y) {
        if (displayId < 0) { L("注入失败：还没建屏"); return "没建屏"; }
        long t = System.currentTimeMillis();
        String r;
        try {
            r = oneLine0(sh("input -d " + displayId + " tap " + x + " " + y));
        } catch (Throwable e) {
            r = "异常 " + e;
        }
        L("注入 tap(" + x + "," + y + ") → " + (r == null || r.trim().isEmpty() ? "无输出" : r)
                + "，" + (System.currentTimeMillis() - t) + "ms");
        return r;
    }

    /** 往虚拟屏注入一次滑动 */
    public String swipeAt(int x1, int y1, int x2, int y2, int ms) {
        if (displayId < 0) return "没建屏";
        return oneLine0(sh("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms));
    }

    /**
     * 长按拖动：按下 → 原地按住 holdMs → 分 steps 步移到终点 → 抬手。
     * 游戏里的「拖拽换位」要求先按住不放，普通的 swipe 一按下就滑，容易被当成划屏。
     * 走 Android 11+ 的 input motionevent；这台机器不支持就退回 swipe，并在日志里说明。
     */
    public String dragAt(int x1, int y1, int x2, int y2, int holdMs, int steps, int stepMs) {
        if (displayId < 0) return "没建屏";
        long t = System.currentTimeMillis();
        String r = oneLine0(sh("input -d " + displayId + " motionevent DOWN " + x1 + " " + y1));
        boolean ok = !badInject(r);
        if (ok) {
            quiet(holdMs);
            for (int i = 1; i <= steps; i++) {
                int x = x1 + (x2 - x1) * i / steps;
                int y = y1 + (y2 - y1) * i / steps;
                String m = oneLine0(sh("input -d " + displayId + " motionevent MOVE " + x + " " + y));
                if (badInject(m)) { ok = false; L("  motionevent MOVE 失败：" + m); break; }
                quiet(stepMs);
            }
            if (ok) {
                String u = oneLine0(sh("input -d " + displayId + " motionevent UP " + x2 + " " + y2));
                if (badInject(u)) { ok = false; L("  motionevent UP 失败：" + u); }
            }
        }
        if (!ok) {
            L("  motionevent 走不通，退回 swipe 一次性拖");
            r = oneLine0(sh("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2
                    + " " + (holdMs + steps * stepMs)));
        }
        L("注入 drag(" + x1 + "," + y1 + ")→(" + x2 + "," + y2 + ") 按住 " + holdMs
                + "ms " + (ok ? "分 " + steps + " 步" : "swipe") + "，耗时 " + (System.currentTimeMillis() - t) + "ms");
        return r;
    }

    private static boolean badInject(String r) {
        if (r == null) return false;
        String s = r.toLowerCase();
        return s.contains("error") || s.contains("exception") || s.contains("unknown")
                || s.contains("usage") || s.contains("unrecognized") || s.contains("no such");
    }

    private static void quiet(long ms) {
        try { Thread.sleep(Math.max(1, ms)); } catch (Throwable ignored) {}
    }

    /**
     * 只关「屏幕面板」的电源，设备本身继续醒着（scrcpy 的 --turn-screen-off 就是这套）。
     * 和按键关屏的区别：按键关屏会让系统进入休眠态、把所有 Activity 停掉，游戏跟着暂停；
     * 这里只把面板输出关掉，系统仍是 awake，虚拟屏照常渲染，游戏不会掉帧。
     * 走 SurfaceControl 的隐藏接口，反射失败就返回错误由上层回退到按键关屏。
     */
    public String panelPower(int mode) {          /* 0=面板断电，1=面板点亮 */
        Throwable last = null;
        /* ① 新版签名：setDisplayPowerMode(IBinder displayToken, int mode) */
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            Object token = null;
            for (String gn : new String[]{"getInternalDisplayToken", "getDefaultDisplayToken"}) {
                try {
                    java.lang.reflect.Method m = sc.getDeclaredMethod(gn);
                    m.setAccessible(true);
                    token = m.invoke(null);
                    if (token != null) { L("面板电源：屏 token 来自 " + gn); break; }
                } catch (Throwable ignored) {}
            }
            if (token == null) {
                /* 退一步：用物理屏 id 取 token */
                java.lang.reflect.Method ids = sc.getDeclaredMethod("getPhysicalDisplayIds");
                ids.setAccessible(true);
                long[] arr = (long[]) ids.invoke(null);
                java.lang.reflect.Method tok = sc.getDeclaredMethod("getPhysicalDisplayToken", long.class);
                tok.setAccessible(true);
                if (arr != null && arr.length > 0) token = tok.invoke(null, arr[0]);
            }
            if (token == null) { L("面板电源：拿不到屏 token"); return "拿不到屏 token"; }
            java.lang.reflect.Method set = sc.getDeclaredMethod("setDisplayPowerMode",
                    android.os.IBinder.class, int.class);
            set.setAccessible(true);
            set.invoke(null, token, mode);
            L("面板电源：setDisplayPowerMode(" + mode + ") 调用成功，设备保持唤醒");
            return "ok";
        } catch (Throwable t) {
            last = t;
            L("面板电源：反射失败（" + t + "），准备回退");
        }
        return "失败：" + last;
    }

    public void release() {
        try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        vd = null;
        reader = null;
        displayId = -1;
    }
}