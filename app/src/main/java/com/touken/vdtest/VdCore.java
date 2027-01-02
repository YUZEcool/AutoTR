package com.touken.vdtest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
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
    /* 所有调试产物统一落在一个目录下：AutoTR/debug/
       （整屏截图、刀剑页逐屏取证、地图标定图……），要发给开发排查就整个目录打包，
       调试完把「保存调试取证」关掉或清缓存即可，不会再散落在几个目录里。 */
    public static final String SUB_SHOT = "debug";
    public static final String SUB_SHOT_IMG = "shot";           /* debug/shot：随手截的证据图 */
    public static final String SUB_SHOT_SWORD = "sword";        /* debug/sword：刀剑页 */
    public static final String SUB_SHOT_SWORD_SEQ = "sword/seq";/* debug/sword/seq：逐屏图 + rows.tsv */

    /** 「保存调试取证」开关：**默认关**。这是给开发者排查问题用的，普通使用不需要开，
        关着就不往 debug/ 写任何文件（日志照写、流程不受影响）。 */
    public static volatile boolean DBG_ON = false;

    private static void mkdirs(String path) {
        try { java.io.File d = new java.io.File(path); if (!d.exists()) d.mkdirs(); } catch (Throwable ignored) {}
    }

    /** debug/ 下某个子目录，顺带建好 */
    public static String dbgDir(String sub) {
        String p = OUT_DIR + "/" + SUB_SHOT + (sub == null || sub.isEmpty() ? "" : "/" + sub);
        mkdirs(p);
        return p;
    }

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
    public static String shotDir() { return OUT_DIR + "/" + SUB_SHOT; }   /* 旧名字保留：debug/ */
    public static String shotImgDir() { return dbgDir(SUB_SHOT_IMG); }
    public static String swordDir() { return dbgDir(SUB_SHOT_SWORD); }
    public static String swordSeqDir() { return dbgDir(SUB_SHOT_SWORD_SEQ); }

    /* 基准档：与实机 2772x1280、density 512 一致（比例 2.1656:1，锁定） */
    public static final int BASE_W = 2772;
    public static final int BASE_H = 1280;
    public static final int BASE_DPI = 512;

    /* 16:9 档：游戏自己被限制在 16:9 内容区，直接用这个尺寸就没黑边 */
    public static final int W169 = 2272;
    public static final int H169 = 1280;

    /* Virtual display flags that are @hide in the framework; values match MaaMeow. */
    private static final int VDF_SUPPORTS_TOUCH = 1 << 6;
    private static final int VDF_DESTROY_CONTENT = 1 << 8;
    private static final int VDF_TRUSTED = 1 << 10;
    private static final int VDF_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int VDF_ALWAYS_UNLOCKED = 1 << 12;
    private static final int VDF_NO_TOUCH_FEEDBACK = 1 << 13;
    private static final int VDF_OWN_FOCUS = 1 << 14;
    private static final int VDF_DEVICE_DISPLAY_GROUP = 1 << 15;
    private static final int VDF_NO_STEAL_TOP_FOCUS = 1 << 16;
    /* Display.getFlags() bit that tells whether the display really got its own focus. */
    private static final int DF_OWN_FOCUS = 1 << 11;

    /** 建屏时实际用上的那档 flag（可给界面/日志显示） */
    private volatile int vdFlags = 0;
    private volatile int vdTier = -1;
    private volatile boolean vdOwnFocus = false;

    public interface Log {
        void line(String s);
    }

    private final Context act;
    private final Log log;

    private VirtualDisplay vd;
    private ImageReader reader;
    private VdHostClient host;
    private int displayId = -1;

    /* 画面预览：把虚拟屏的帧实时画到 App 界面上 */
    public interface Preview { void frame(Bitmap bmp); }
    private Preview preview;
    private int previewDiv = 3;
    private Object previewOwner;
    private volatile Bitmap lastFrame;
    private final java.util.concurrent.atomic.AtomicBoolean previewPending =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private long lastFrameAt = 0;
    private int frameCount = 0;

    /* 取帧：上限 12fps（80ms 一帧）。之前是 5fps（200ms），预览一卡一卡，
       判定拿到的帧最老可能 200ms —— 结算/过场/切页那一下就会按旧画面判。
       两块缓冲轮换复用，避免每帧新建一张 14MB 位图（12fps 下等于 170MB/s 的分配）。
       这里只改「多久取一帧、怎么复用」，判定的阈值、坐标、分支一律不动。 */
    private static final int FRAME_MS = 80;
    private final Object frameLock = new Object();
    private Bitmap fbA, fbB;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread frameThread;
    private long capN = 0, capCostSum = 0, capCostMax = 0, capGapMax = 0, capStartAt = 0;
    private int curW = BASE_W, curH = BASE_H;
    private int curDpi = BASE_DPI;

    /**
     * 建屏固定公有屏。曾经试过不设 PUBLIC 建私有屏（想让多任务界面列不出那张黑卡），
     * 实测私有屏在 App 退到后台后点击全被系统拒 —— 画面照出、脚本却一下都点不动，
     * 直接毁掉后台挂机。所以 PUBLIC 不能去掉，黑卡只能从别的角度处理。
     */
    public static final String PREF = "vd_pref";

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

    void L(String s) {
        /* 每次注入、每次轮询都打一行，只进详细日志（落盘那份），不刷运行日志面板 */
        if (s != null && (s.startsWith("注入 ") || s.startsWith("轮询 "))) {
            VdService.detail(s);
            return;
        }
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

    /** 只看 Shizuku 连没连上，不打日志（建屏前的探测用） */
    private boolean shizukuPing() {
        try {
            if (!Shizuku.pingBinder()) return false;
            if (Shizuku.isPreV11()) return false;
            return Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 起一个长活进程：返回的 Process 由调用方持有，不用 destroy 就不结束 */
    public Process shHold(String cmd) {
        try {
            java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            return (Process) m.invoke(null, new String[]{"sh", "-c", cmd}, null, null);
        } catch (Throwable t) {
            return null;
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
    /**
     * 开跑前的可用性自检：屏在、宿主活着。
     *
     * 之前的问题：停止任务时宿主进程被 pkill 掉，但虚拟屏还留着（id 仍 >=0）。
     * 再次「开始任务」时判断走的是「已经有屏 → 不用建」，于是既没有宿主可注入、
     * 也没有宿主帧流，表现就是画面还看得见、流程却卡在一个界面怎么点都不动。
     * 所以开跑前必须确认宿主还活着，不活着就整块重建（createDisplay 会先 release）。
     */
    public boolean readyForTask() {
        if (displayId < 0) return false;
        if (host == null || !host.alive()) return false;
        return true;
    }

    public boolean createDisplay() { return createDisplay(BASE_W, BASE_H, BASE_DPI); }

    public boolean createDisplay(int w, int h, int dpi) {
        try {
            release();
            this.curW = w; this.curH = h; this.curDpi = dpi;

            /* OWN_FOCUS / TRUSTED 这些位要 ADD_TRUSTED_DISPLAY 特权，普通 App 建屏永远被拒
               （MaaMeow 的建屏代码跑在 shell 身份的 app_process 里，所以它拿得到）。
               这里先让提权宿主去建；起不来就静默退回下面原来那套 App 身份建屏。 */
            if (shizukuPing()) {
                host = VdHostClient.start(this, act, w, h, dpi);
                if (host != null) {
                    displayId = host.displayId;
                    vdFlags = host.flags;
                    vdTier = host.tier;
                    vdOwnFocus = host.ownFocus;
                    L("虚拟屏已建（shell 身份宿主）：id=" + displayId + "，尺寸 " + host.width + "x" + host.height
                            + "，dpi " + dpi + "，flags=0x" + Integer.toHexString(vdFlags)
                            + "（第 " + vdTier + " 档）");
                    L("  隔离自检：独立焦点=" + (vdOwnFocus ? "是（键盘/别的 App 抢不走）" : "否（和主屏共用焦点）"));
                    verifyDisplay();
                    return true;
                }
                L("提权宿主不可用，退回 App 身份建屏（独立焦点仍然拿不到）");
            }

            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            Surface surface = reader.getSurface();
            lastFrame = null;
            frameCount = 0;
            /* 一帧 14MB，RGBA 转换 + 缩放要 30ms 上下：以前挂在主线程上，
               主线程一忙（界面刷新、脚本判定）帧就掉到 5fps，判定还吃到旧帧。
               这里单独开一条带 Looper 的线程专门做取帧。 */
            if (frameThread == null) {
                frameThread = new HandlerThread("vd-frames");
                frameThread.start();
            }
            reader.setOnImageAvailableListener(r -> onFrame(r), new Handler(frameThread.getLooper()));

            /* PUBLIC is mandatory: a private display rejects injection while the owner
               app is in background, which would kill unattended play. On top of it we
               ask for the flags MaaMeow uses, in tiers, so a ROM that refuses them
               quietly falls back instead of failing the whole display:
               OWN_DISPLAY_GROUP  -> own power group, the main screen going dark no longer
                                     takes this display down with it
               OWN_FOCUS / NO_STEAL_TOP_FOCUS -> the display keeps its own input focus,
                                     so a popped keyboard or another app cannot steal taps
               ALWAYS_UNLOCKED / TRUSTED -> stays usable and injectable in background */
            DisplayManager dm = (DisplayManager) act.getSystemService(Context.DISPLAY_SERVICE);
            int base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
            int common = base | VDF_SUPPORTS_TOUCH | VDF_DESTROY_CONTENT | VDF_NO_TOUCH_FEEDBACK;
            /* One rejected flag kills the whole create call, so try the most wanted
               combinations separately instead of all-or-nothing. */
            int[] tiers;
            if (Build.VERSION.SDK_INT >= 34) {
                tiers = new int[]{
                        common | VDF_TRUSTED | VDF_OWN_DISPLAY_GROUP | VDF_ALWAYS_UNLOCKED
                                | VDF_OWN_FOCUS | VDF_DEVICE_DISPLAY_GROUP | VDF_NO_STEAL_TOP_FOCUS,
                        common | VDF_OWN_FOCUS | VDF_NO_STEAL_TOP_FOCUS,
                        common | VDF_OWN_DISPLAY_GROUP | VDF_ALWAYS_UNLOCKED,
                        base
                };
            } else if (Build.VERSION.SDK_INT >= 33) {
                tiers = new int[]{
                        common | VDF_TRUSTED | VDF_OWN_DISPLAY_GROUP | VDF_ALWAYS_UNLOCKED,
                        common | VDF_OWN_DISPLAY_GROUP | VDF_ALWAYS_UNLOCKED,
                        base
                };
            } else {
                tiers = new int[]{common, base};
            }
            int used = -1;
            String why = "";
            for (int i = 0; i < tiers.length && vd == null; i++) {
                try {
                    vd = dm.createVirtualDisplay("touken-vd", w, h, dpi, surface, tiers[i], null, null);
                    if (vd != null) { used = i; }
                } catch (Throwable t) {
                    why = "（第 " + i + " 档被拒：" + t + "）";
                }
            }
            vdFlags = used >= 0 ? tiers[used] : 0;
            vdTier = used;

            if (vd == null) {
                L("createVirtualDisplay 返回 null（系统拒绝了）" + why);
                return false;
            }
            displayId = vd.getDisplay().getDisplayId();
            int df = vd.getDisplay().getFlags();
            /* OWN_FOCUS 在 Display.getFlags() 里的位号随版本挪过（1<<10 / 1<<11 都见过），
               两位都看一遍，并把这串原始 flags 打进日志，下次就不用猜 */
            vdOwnFocus = (df & DF_OWN_FOCUS) != 0 || (df & (1 << 10)) != 0;
            L("虚拟屏已建：id=" + displayId + "，尺寸 " + w + "x" + h + "，dpi " + dpi
                    + "，displayFlags=0x" + Integer.toHexString(df)
                    + "，旋转 " + vd.getDisplay().getRotation()
                    + "，建屏方式=公有屏（PUBLIC），flags=0x" + Integer.toHexString(vdFlags)
                    + "（第 " + vdTier + " 档）" + why);
            L("  隔离自检：独立焦点=" + (vdOwnFocus ? "是（键盘/别的 App 抢不走）" : "否（和主屏共用焦点）")
                    + "，独立电源组=" + (vdTier >= 0 && (vdFlags & VDF_OWN_DISPLAY_GROUP) != 0 ? "已申请" : "未申请")
                    + "，常解锁=" + ((vdFlags & VDF_ALWAYS_UNLOCKED) != 0 ? "是" : "否"));
            if (!vdOwnFocus) {
                L("  ⚠ 这版系统把独立焦点拒了，本版只能退回和主屏共用焦点；下一版改走 shell 身份建屏（MaaMeow 就是这么拿到的）");
            }
            verifyDisplay();
            return true;
        } catch (Throwable t) {
            L("建虚拟屏失败：" + t);
            L("  （如果是 SecurityException / 权限不足，说明普通 App 建屏被系统挡了，"
                    + "这一步就得换成 shell 身份建屏的方案）");
            return false;
        }
    }

    /** 虚拟屏来了一帧：限速解码（12fps 上限）、复用缓冲、缩放后交给界面预览 */
    private void onFrame(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = System.currentTimeMillis();
            long gap = now - lastFrameAt;
            if (gap < FRAME_MS) { return; }            /* 上限 12 fps */
            lastFrameAt = now;
            if (capStartAt == 0) capStartAt = now;

            long t0 = System.nanoTime();
            Bitmap target = nextTarget();
            if (target == null) return;
            if (!fill(target, img)) return;
            frameCount++;

            long cost = (System.nanoTime() - t0) / 1000000L;
            capN++;
            capCostSum += cost;
            if (cost > capCostMax) capCostMax = cost;
            if (gap > 0 && gap < 10000 && gap > capGapMax) capGapMax = gap;

            /* 预览用 1/3 尺寸，省内存；截图与判定仍用原始帧 */
            int div = previewDiv;
            int pw = Math.max(1, curW / div), ph = Math.max(1, curH / div);
            Bitmap small = Bitmap.createScaledBitmap(target, pw, ph, true);
            if (preview != null) preview.frame(small);
            else small.recycle();
        } catch (Throwable ignored) {
        } finally {
            if (img != null) try { img.close(); } catch (Throwable ignored) {}
        }
    }

    /** 轮换取哪块缓冲：刚发布的那块不动，写另一块，消费者拿到的帧 80ms 内不会被覆盖 */
    private Bitmap nextTarget() {
        synchronized (frameLock) {
            if (fbA == null || fbA.getWidth() != curW || fbA.getHeight() != curH) {
                if (fbA != null) { fbA.recycle(); fbA = null; }
                if (fbB != null) { fbB.recycle(); fbB = null; }
                lastFrame = null;
                fbA = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888);
                fbB = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888);
            }
            return (lastFrame == fbA) ? fbB : fbA;
        }
    }

    /** 把这一帧的像素灌进复用缓冲（写完整帧后才发布，外面看不到半张图） */
    private boolean fill(Bitmap target, Image img) {
        try {
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            buf.rewind();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPad = rowStride - pixelStride * curW;
            if (rowPad == 0) {
                target.copyPixelsFromBuffer(buf);
            } else {
                Bitmap full = toBitmap(img);
                if (full == null) return false;
                new Canvas(target).drawBitmap(full, 0, 0, null);
                full.recycle();
            }
            synchronized (frameLock) { lastFrame = target; }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 取帧统计（给心跳日志看真实帧率，别靠感觉猜） */
    public String frameStats() {
        long n = capN;
        if (n == 0 || capStartAt == 0) return "取帧：还没开始";
        long span = Math.max(1, System.currentTimeMillis() - capStartAt);
        String fps = String.format(java.util.Locale.US, "%.1f", n * 1000.0 / span);
        long avg = capCostSum / n;
        return "取帧 " + fps + "/s，转图均 " + avg + "ms 峰 " + capCostMax + "ms，帧间隔峰 " + capGapMax + "ms";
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

        /* 新任务要 FLAG_ACTIVITY_NEW_TASK（0x10000000）。
           再叠加 FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS（0x00800000），直接写进 -f 的数值，
           和 --activity-exclude-from-recents 一起上，双保险：某条参数被 am 吞了也还有另一条生效。
           目的是让这个任务不要登记进「最近任务」，免得你在多任务界面误点到那张黑卡。 */
        String launch = "am start --display " + displayId + " --activity-exclude-from-recents"
                + " -f 0x10800000 -n " + component;
        String r1 = sh(launch);
        if (!r1.startsWith("[0]")) {
            L("换 cmd activity start-activity 再来一次");
            r1 = sh("cmd activity start-activity --display " + displayId
                    + " --activity-exclude-from-recents -f 0x10800000 -n " + component);
            L("start-activity → " + oneLine0(r1));
        }
        try { Thread.sleep(2500); } catch (Throwable ignored) {}

        L("前台/显示核对：" + oneLine0(sh(
                "dumpsys activity activities | grep -E 'ResumedActivity|topResumedActivity|mDisplayId' | head -8")));
        L("屏幕列表：" + oneLine0(sh(
                "dumpsys display | grep -E 'DisplayDeviceInfo|mDisplayId=' | head -12")));

        boolean ok = r1.contains("[0]") || r1.contains("Starting:");
        if (!ok) L("am start 没成功（返回码不是 0），这一步就得换 VDM（虚拟设备）那档");
        else {
            /* 核对「最近任务」里到底还挂着没有：0 次=没登记，能直接看到就说明这条路没生效 */
            String rec = oneLine0(sh("dumpsys activity recents | grep -c " + GAME_PKG));
            L("最近任务核对：recents 里出现游戏 " + (rec == null ? "?" : rec.trim()) + " 次"
                    + "（0 = 没登记，多任务界面看不到它）");
            L("  任务标记：" + oneLine0(sh(
                    "dumpsys activity activities | grep -E 'excludeFromRecents=' | head -4")));
        }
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
        if (reader == null && host == null) { L("还没建屏，没法截图"); return null; }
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

            File f = tmpFile(name);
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
            long kb = f.length() / 1024;
            L("  画面分布：" + area);
            String where = publish(f, "shot", name);   /* 直接进缓存目录的 shot/，面板和提示都说这里 */
            /* 刚写进去的这张图如果被媒体库收了，把那条记录删掉，相册里就不会冒出来 */
            try { sh("content delete --uri content://media/external/images/media "
                    + "--where \"_data='" + OUT_DIR + "/shot/" + name + "'\""); } catch (Throwable ignored) {}
            L("已截图 → " + where + "（" + kb + " KB，平均亮度 "
                    + (cnt > 0 ? sum / cnt : -1) + "，<8 基本就是全黑）");
            File shot = new File(OUT_DIR + "/shot/" + name);
            /* 只有确认存到 AutoTR/shot/ 了才删中间帧；没存成就把中间帧留着，别让这张图凭空消失 */
            if (shot.exists() && shot.length() == f.length()) {
                try { f.delete(); } catch (Throwable ignored) {}
            } else {
                L("  ⚠ 这张图没写进 AutoTR/shot/，中间帧先留着：" + f.getAbsolutePath());
                return f;
            }
            return shot;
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

    /** 手动「清除缓存」：整个缓存目录清空，只留一个 .nomedia（挡住相册，0 字节，不算内容） */
    public String cleanOutput() {
        return cleanOutput(false);
    }

    /**
     * 清空输出目录：
     *   keepMaps=true（每 7 天自动清理）：只清 log/、shot/
     *   keepMaps=false（设置页手动清除）：目录下所有东西全删（log、shot、maps、guide 课表、旧版留下的
     *   模板/、模板底图/、流程.txt 一并清），只留 .nomedia 标记 —— 缓存目录里不放任何需要长期保留的东西
     *   需要长期用的资源一律随 APK 下发（assets/tpl、assets/swordbook），配置在 SharedPreferences
     */
    public String cleanOutput(boolean keepMaps) {
        if (!shizukuReady()) return "自动清理跳过：Shizuku 未授权";
        /* 手动清除时把后台日志也清掉：日志写在 App 内部目录里（读图/注入明细），不清就永远占着；
           App 私有 cache 目录里存的是中间截图（整屏 PNG、刀账逐屏图），也一起扫掉 */
        if (!keepMaps && act != null) {
            try { new java.io.FileOutputStream(new File(act.getFilesDir(), "运行日志.txt")).close(); }
            catch (Throwable ignored) {}
            try {
                File[] fs = act.getCacheDir().listFiles();
                if (fs != null) for (File f : fs) { try { deleteTree(f); } catch (Throwable ignored) {} }
            } catch (Throwable ignored) {}
        }
        try {
            String cmd = "D='" + OUT_DIR + "'; "
                    + "mkdir -p \"$D/log\" \"$D/shot\"; "
                    + "n=$(find \"$D/log\" -type f 2>/dev/null | wc -l); "
                    + "m=$(find \"$D/shot\" -type f 2>/dev/null | wc -l); "
                    + "sz=$(du -sk \"$D\" 2>/dev/null | awk '{print $1+0}'); "
                    + "rm -rf \"$D/log\"/* \"$D/shot\"/* 2>/dev/null; "
                    + (keepMaps ? "" : "find \"$D\" -mindepth 1 -maxdepth 1 ! -name '.nomedia' -exec rm -rf {} + 2>/dev/null; "
                        + "mkdir -p \"$D\" \"$D/log\" \"$D/shot\"; touch \"$D/.nomedia\"; ")
                    + (keepMaps ? "" : ("TMP='" + tmpLegacyDir() + "'; "
                        + "if [ -n \"$TMP\" ] && [ -d \"$TMP\" ]; then "
                        + "rm -rf \"$TMP\"/* 2>/dev/null; fi; "))
                    + "left=$(ls -1A \"$D\" 2>/dev/null | tr '\\n' '|'); "
                    + "echo \"CLEANED:$n:$m:$sz:$left\"";
            String r = sh(cmd);
            if (r == null) return "自动清理失败：没有输出";
            int i = r.indexOf("CLEANED:");
            if (i < 0) return "自动清理失败：" + oneLine0(r);
            String[] v = r.substring(i + 8).trim().split(":");
            int n = parseInt(v.length > 0 ? v[0] : "0");
            int m = parseInt(v.length > 1 ? v[1] : "0");
            int kb = parseInt(v.length > 2 ? v[2] : "0");
            String left = v.length > 3 ? v[3].replace("|", "、").replace(".nomedia、", "")
                    .replace("、.nomedia", "").replace(".nomedia", "").trim() : "";
            String keep = left.isEmpty() ? "" : "；目录里剩下的：" + left;
            String mapsNote = keepMaps ? "（maps/ 里的标定图保留）" : "";
            if (!keepMaps) {
                return "清除完成，原占用 " + kb + " KB";
            }
            if (n == 0 && m == 0) return "自动清理：log/ 和 shot/ 本来就是空的" + mapsNote + keep;
            return "自动清理完成：日志 " + n + " 个、截图 " + m + " 张，原占用 " + kb + " KB"
                    + mapsNote + keep;
        } catch (Throwable t) {
            return "自动清理出错：" + t;
        }
    }

    /** App 私有 cache 目录现在多大（KB），用于和手机存储里显示的数字对齐 */
    private int cacheDirKb() {
        try {
            File d = (act == null) ? null : act.getCacheDir();
            long b = sizeOf(d);
            return (int) (b / 1024);
        } catch (Throwable t) { return 0; }
    }

    private static long sizeOf(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] cs = f.listFiles();
        if (cs != null) for (File c : cs) sum += sizeOf(c);
        return sum;
    }

    /** 递归删除文件或整个目录 */
    private static void deleteTree(File f) {
        if (f == null) return;
        if (f.isDirectory()) {
            File[] cs = f.listFiles();
            if (cs != null) for (File c : cs) deleteTree(c);
        }
        f.delete();
    }

    /** 旧版把中间帧丢在 App 外部私有目录里，这里给清理和统计用（没有就返回空串） */
    private String tmpLegacyDir() {
        try {
            File d = (act == null) ? null : act.getExternalFilesDir(null);
            return d == null ? "" : d.getAbsolutePath();
        } catch (Throwable t) { return ""; }
    }

    /** 设置页显示用：缓存目录下所有文件（.nomedia 那个标记不算）有几个、几张贴图、共多大 */
    public String cacheStat() {
        if (!shizukuReady()) return "—";
        try {
            String cmd = "D='" + OUT_DIR + "'; "
                    + "n=$(find \"$D\" -type f ! -name '.nomedia' 2>/dev/null | wc -l); "
                    + "m=$(find \"$D\" -type f -name '*.png' 2>/dev/null | wc -l); "
                    + "sz=$(du -sk \"$D\" 2>/dev/null | awk '{print $1+0}'); "
                    + "T='" + tmpLegacyDir() + "'; "
                    + "ez=0; if [ -n \"$T\" ] && [ -d \"$T\" ]; then ez=$(du -sk \"$T\" 2>/dev/null | awk '{print $1+0}'); fi; "
                    + "echo \"STAT:$n:$m:$sz:$ez\"";
            String r = sh(cmd);
            if (r == null) return "—";
            int i = r.indexOf("STAT:");
            if (i < 0) return "—";
            String[] v = r.substring(i + 5).trim().split(":");
            int n = parseInt(v.length > 0 ? v[0] : "0");
            int m = parseInt(v.length > 1 ? v[1] : "0");
            int kb = parseInt(v.length > 2 ? v[2] : "0");
            int extra = parseInt(v.length > 3 ? v[3] : "0");
            int total = kb + extra + cacheDirKb();   /* 加上 App 私有 cache 里的中间截图，跟手机里看到的对得上 */
            return total >= 1024 ? String.format(java.util.Locale.US, "%.1f MB", total / 1024f) : (total + " KB");
        } catch (Throwable t) {
            return "—";
        }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return 0; }
    }

    /**
     * 中间帧一律写系统缓存目录（App 自己的 cache/）：
     * 系统能自动回收，手机里「清除缓存」也能清掉，不再堆在 Android/data/.../files/ 里越积越大。
     */
    public File tmpFile(String name) {
        File dir = (act == null) ? null : act.getCacheDir();
        if (dir == null && act != null) dir = act.getFilesDir();
        if (dir == null) dir = new File("/data/local/tmp");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, name);
    }

    /** 把 App 私有目录里的文件复制到缓存目录（OUT_DIR）或它的子目录，用 shell 身份写 */
    public String publish(File src, String name) { return publish(src, null, name); }

    public String publish(File src, String sub, String name) {
        if (src == null || !src.exists()) return "源文件不存在";
        final String dir = (sub == null || sub.isEmpty()) ? OUT_DIR : OUT_DIR + "/" + sub;
        /* 先走 App 自己的文件接口写（有全盘读写权限，不依赖 Shizuku）：日志和截图不能因为
           Shizuku 没起来就丢，这一步失败才退回 shell / Download */
        if (copyDirect(src, sub, name)) return "已写入 " + dir + "/" + name;
        try {
            sh("mkdir -p \"" + dir + "\"");
            /* 写图之前先把 .nomedia 补回来，避免刚清过缓存的那一下把图漏进相册 */
            sh("touch \"" + OUT_DIR + "/.nomedia\"");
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

    /**
     * 直接用 Java 文件接口把 src 复制到 AutoTR/<sub>/<name>（App 有全盘读写权限）。
     * 成功返回 true；目录建不起来、写一半失败都返回 false，好让调用方别删掉源文件。
     */
    public static boolean copyDirect(File src, String sub, String name) {
        try {
            if (src == null || !src.exists()) return false;
            File dir = new File(OUT_DIR + ((sub == null || sub.isEmpty()) ? "" : "/" + sub));
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) return false;
            File nomedia = new File(OUT_DIR, ".nomedia");
            if (!nomedia.exists()) { try { nomedia.createNewFile(); } catch (Throwable ignored) {} }
            File dst = new File(dir, name);
            java.io.FileInputStream in = new java.io.FileInputStream(src);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
            return dst.exists() && dst.length() == src.length();
        } catch (Throwable t) {
            return false;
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

    /**
     * 看门狗用：把游戏唤回来。
     * 唤醒键必须带 -d 打在虚拟屏上：不带 -d 会发到主屏，用户在用别的 App 时会被无端点亮，
     * 这就是「后台跑着会影响我操作其他界面」的一条来源。
     * 拉起前先确认虚拟屏还在：屏没了还 am start，游戏有几率跑到主屏上盖住用户的界面。
     */
    public String revive() {
        if (displayId < 0) return "没建屏";
        StringBuilder sb = new StringBuilder();
        String alive = oneLine0(sh("dumpsys display | grep -c 'mDisplayId=" + displayId + "'"));
        boolean has = alive != null && !alive.trim().isEmpty() && !"0".equals(alive.trim());
        sb.append("屏在=").append(has ? "是" : "否（" + alive + "）");
        if (has) {
            sb.append(" 唤醒=").append(oneLine0(sh("input -d " + displayId + " keyevent KEYCODE_WAKEUP")));
            sb.append(" 拉起=").append(oneLine0(sh("am start --display " + displayId
                    + " --activity-exclude-from-recents -f 0x10800000 -n "
                    + GAME_PKG + "/com.google.firebase.MessagingUnityPlayerActivity")));
        } else {
            sb.append(" 跳过唤醒/拉起（虚拟屏不在了，不能碰真机屏幕）");
        }
        return sb.toString();
    }

    public int getDisplayId() { return displayId; }

    /** Wake this virtual display only; the main screen is never touched. */
    public String wakeDisplay() {
        if (displayId < 0) return "没建屏";
        return oneLine0(sh("input -d " + displayId + " keyevent KEYCODE_WAKEUP"));
    }

    /**
     * Is the game window the focused window of our virtual display?
     * 1 = yes, 0 = the display has no focused window (game drifted to the main screen,
     * or something else took it), -1 = cannot tell.
     */
    public int gameFocusOnDisplay() {
        if (displayId < 0) return -1;
        try {
            String r = sh("dumpsys window displays | grep -A12 'Display: mDisplayId=" + displayId + "' | head -14");
            if (r == null || !r.startsWith("[0]")) return -1;
            if (r.contains(GAME_PKG)) return 1;
            if (r.contains("mCurrentFocus=null")) return 0;
            return -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Flags actually in effect, for logs and the status page. */
    public String displayFlagsText() {
        return "flags=0x" + Integer.toHexString(vdFlags) + "，档=" + vdTier
                + "，独立焦点=" + (vdOwnFocus ? "是" : "否");
    }

    public boolean ownFocus() { return vdOwnFocus; }

    public int frameCount() { return frameCount; }


    /** 提权宿主送来一帧原始 RGBA（2772x1280x4）：灌进复用缓冲后发布 */
    boolean pushRawFrame(ByteBuffer bb, int w, int h, long ts) {
        if (w != curW || h != curH) return false;
        Bitmap target = nextTarget();
        if (target == null) return false;
        long t0 = System.nanoTime();
        try {
            bb.position(0);
            target.copyPixelsFromBuffer(bb);
        } catch (Throwable t) {
            return false;
        }
        frameCount++;
        lastFrameAt = System.currentTimeMillis();
        synchronized (frameLock) { lastFrame = target; }

        long cost = (System.nanoTime() - t0) / 1000000L;
        capN++;
        capCostSum += cost;
        if (cost > capCostMax) capCostMax = cost;
        if (capStartAt == 0) capStartAt = System.currentTimeMillis();

        int div = previewDiv;
        /* 预览跟不上就丢帧：远程页铺满整屏时，每帧都要新建一张缩放位图扔到主线程，
           主线程一忙就堆成几十张（半分辨率一张 3.5MB），内存和 GC 一起拖住帧管线，
           最狠的时候整页黑屏。上一张还没画完就跳过这一帧，判定用的 lastFrame 照常更新。 */
        if (!previewPending.compareAndSet(false, true)) return true;
        final Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(
                    target, Math.max(1, curW / div), Math.max(1, curH / div), true);
        } catch (Throwable t) {
            previewPending.set(false);
            return true;
        }
        /* 宿主帧是工作线程送来的，预览必须回主线程刷，否则 ImageView 可能报跨线程 */
        mainHandler.post(() -> {
            try {
                Preview p = preview;
                if (p != null) p.frame(small);
                else small.recycle();
            } catch (Throwable ignored) {
            } finally {
                previewPending.set(false);
            }
        });
        return true;
    }

    /**
     * 现抓一帧（走 shell screencap）。
     * 画面静止时这块虚拟屏不一定还吐帧，ImageReader 里那张 lastFrame 就会停在旧画面上；
     * 需要「点完立刻看结果」的地方用它来兜底。
     */
    public Bitmap snapshotDirect() {
        if (displayId < 0 || act == null) return snapshot();
        File f = null;
        try {
            f = tmpFile("cap_now.png");
            String r = sh("screencap -d " + displayId + " " + f.getAbsolutePath());
            if (!r.startsWith("[0]") || !f.exists() || f.length() < 1024) return snapshot();
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b == null) return snapshot();
            if (b.getWidth() != curW || b.getHeight() != curH) {
                Bitmap sc = Bitmap.createScaledBitmap(b, curW, curH, true);
                if (sc != b) b.recycle();
                b = sc;
            }
            return b;
        } catch (Throwable t) {
            return snapshot();
        } finally {
            if (f != null && f.exists()) f.delete();
        }
    }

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

    /** 自动驾驶用：把一帧按指定文件名存到缓存目录的 shot/（重伤停止、认不出停机那类诊断图） */
    public String saveFrame(Bitmap b, String name) {
        if (b == null) return "没有帧";
        try {
            /* 尺寸不缩放，保持原生 2772×1280；只用 JPEG 压小体积，方便手机上发出去 */
            String ascii = shotName(name);            /* 纯英文文件名，中文名有些地方传不上去 */
            File tmp = tmpFile(ascii);
            FileOutputStream fo = new FileOutputStream(tmp);
            b.compress(Bitmap.CompressFormat.JPEG, 90, fo);
            fo.close();
            long kb = tmp.length() / 1024;
            String where = publish(tmp, SUB_SHOT, ascii);
            File out = new File(OUT_DIR + "/" + SUB_SHOT + "/" + ascii);
            /* 正式那份确实落地了才删中间帧；没落地就留着，别让图凭空不见 */
            if (out.exists() && out.length() == tmp.length()) {
                try { tmp.delete(); } catch (Throwable ignored) {}
            } else {
                L("  ⚠ 图没写进 AutoTR/" + SUB_SHOT + "/，中间帧先留着：" + tmp.getAbsolutePath());
            }
            return "已存图 " + ascii + "（" + kb + " KB）→ " + where;
        } catch (Throwable t) {
            return "存图失败：" + t;
        }
    }

    /** 中文原因 → 纯英文文件名，带时间戳，避免重名 */
    private static String shotName(String why) {
        String tag = "shot";
        if (why != null) {
            if (why.contains("出陣框")) tag = "no_dialog";
            else if (why.contains("催物")) tag = "no_cuimono";
            else if (why.contains("部隊選択")) tag = "no_team";
            else if (why.contains("超时")) tag = "battle_timeout";
            else if (why.contains("战斗")) tag = "battle";
        }
        return tag + "_" + new java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".jpg";
    }

    /** 拿一份当前帧的副本（给 /shot 用） */
    public Bitmap snapshot() {
        synchronized (frameLock) {
            Bitmap b = lastFrame;
            if (b == null || b.isRecycled()) return null;
            try { return b.copy(Bitmap.Config.ARGB_8888, false); } catch (Throwable t) { return null; }
        }
    }

    /** 真机主屏上是不是正弹着输入法（= 用户在打字）。有就一律不注入，免得把他的输入框顶掉 */
    private long imeAt = 0;
    private boolean imeVal = false;
    private long imeSkipAt = 0;
    private String imeRaw = "";

    /** 只认「物理屏上真的挂着一块输入法窗口」这一条：键盘收起来时这块窗口是 null。
        （之前用 mInputShown 判断会误判成 true，导致一次都不点、整场跑不动。）
        现在必须按屏分段看：虚拟屏（游戏那块屏）自己也可能挂一块输入法窗口，
        混在一起判就会在你切到后台时误以为你在打字，整场停住不动。 */
    public boolean imeShown() {
        long now = System.currentTimeMillis();
        if (now - imeAt < 2000) return imeVal;
        imeAt = now;
        String s = null;
        try {
            s = sh("dumpsys window displays | grep -E 'mDisplayId=|mImeWindow=|mCurrentFocus=' | head -40");
        } catch (Throwable ignored) {}
        imeRaw = s == null ? "" : s.trim();
        imeVal = imeOnPhysical(imeRaw);
        return imeVal;
    }

    /** 从 dumpsys window displays 的分段输出里，只看 mDisplayId=0（物理屏）那一段有没有输入法窗口 */
    static boolean imeOnPhysical(String dump) {
        if (dump == null || dump.isEmpty()) return false;
        int cur = -1;
        boolean hit = false;
        StringBuilder proof = new StringBuilder();
        for (String line : dump.split("\n")) {
            String t = line.trim();
            int i = t.indexOf("mDisplayId=");
            if (i >= 0) {
                int j = i + "mDisplayId=".length();
                int k = j;
                while (k < t.length() && Character.isDigit(t.charAt(k))) k++;
                try { cur = Integer.parseInt(t.substring(j, k)); } catch (Throwable e) { cur = -1; }
                continue;
            }
            if (cur == 0 && t.contains("mImeWindow=Window")) {
                hit = true;
                if (proof.length() == 0) proof.append(t);
            }
        }
        if (hit) imeProof = proof.toString();
        return hit;
    }

    public static String imeProof = "";

    private static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (Throwable ignored) {}
    }

    /** 往虚拟屏注入一次点击（x/y 按当前虚拟屏像素），结果与耗时都打进日志，方便判断注入有没有生效 */
    /* 首次点击做一次“点完画面有没有变”的校准：变了说明宿主注入真的落地；
       两次都没变就说明这一页本来就不响应，不当成注入失效，免得误判把好路弃掉。 */
    private static boolean injectCalibrated = false, injectDead = false;

    private static boolean signDiff(int[] a, int[] b) {
        return a != null && b != null && (Math.abs(a[0] - b[0]) > 3 || Math.abs(a[1] - b[1]) > 3);
    }

    /** 宿主进程还活着吗：暂停时宿主被 pkill、或宿主自己崩了，注入和帧流就同时没了 */
    public boolean hostAlive() { return host != null && host.alive(); }

    /**
     * 宿主/屏失效时整块重建（createDisplay 内部先 release）。
     * 以前宿主中途一死，代码只会退回 shell 直点 —— 那条路在独立焦点的虚拟屏上根本不落地，
     * 于是「画面还在、点什么都没反应」，只能靠用户自己点停止再来一遍。这里改成自己重建。
     */
    public synchronized String rebuildNow(String why) {
        L("整块重建（" + why + "）：宿主=" + (host == null ? "无" : (host.alive() ? "活" : "死"))
                + "，屏=" + displayId);
        injectDead = false;
        injectCalibrated = false;
        boolean ok = createDisplay();
        L("  重建结果：" + (ok ? "成功，新屏=" + displayId + "，宿主=活" : "失败（屏或宿主没起来）"));
        /* 新屏是空的：旧屏跟着旧宿主一起没了，游戏窗口还挂在已经不存在的屏上，
           不把它拉过来，新屏只会是黑的 —— 这一步就是「重建完立刻把游戏请回来」。 */
        if (ok) L("  把游戏拉回新屏 → " + oneLine0(revive()));
        return ok ? "ok" : "fail";
    }

    /** 宿主自己那份日志的尾巴（注入失败、进程退出原因都在里面），出问题时直接报进 App 日志 */
    public String hostLogTail(int n) {
        try {
            String r = oneLine0(sh("tail -n " + n + " /data/local/tmp/autotr_vd.log 2>/dev/null"));
            return r == null || r.trim().isEmpty() ? "（宿主日志为空）" : r;
        } catch (Throwable t) {
            return "（读宿主日志失败：" + t + "）";
        }
    }

    public String tapAt(int x, int y) {
        if (displayId < 0) {
            L("注入失败：还没建屏 → 先建");
            rebuildNow("还没建屏");
            if (displayId < 0) return "没建屏";
        }
        if (!hostAlive()) {
            L("注入 tap(" + x + "," + y + ")：宿主不在了（这一下点了不会落地）→ 先重建");
            rebuildNow("宿主已失效");
        }
        long t = System.currentTimeMillis();
        if (injectDead) {
            String r0 = tapAtShell(x, y);
            L("注入 tap(" + x + "," + y + ") → shell 直点（本次会话判定过宿主注入不落地），"
                    + (System.currentTimeMillis() - t) + "ms");
            return r0;
        }
        String r;
        if (host != null && host.alive() && !injectCalibrated) {
            Bitmap b0 = snapshot();
            int[] s0 = frameSign(b0);
            if (b0 != null) b0.recycle();
            boolean ok = host.tap(x, y);
            sleepMs(650);
            Bitmap b1 = snapshot();
            int[] s1 = frameSign(b1);
            if (b1 != null) b1.recycle();
            injectCalibrated = true;
            if (ok && !signDiff(s0, s1)) {
                /* 画面没动：换 shell 直点再试一次（同一个点，首次校准，风险可控） */
                String rs = oneLine0(sh("input -d " + displayId + " tap " + x + " " + y));
                sleepMs(650);
                Bitmap b2 = snapshot();
                int[] s2 = frameSign(b2);
                if (b2 != null) b2.recycle();
                if (signDiff(s1, s2)) {
                    injectDead = true;
                    L("校准：宿主注入点完画面不动，shell 直点一动就变 → 判定宿主注入被吞，本次会话全部改走 shell 直点（" + rs + "）");
                    L("注入 tap(" + x + "," + y + ") → shell 直点，"
                            + (System.currentTimeMillis() - t) + "ms");
                    return rs;
                }
                L("校准：宿主注入点完画面没变（换成 shell 直点也没变）→ 这一页本来就不响应，继续用宿主注入");
            } else if (ok) {
                L("校准：宿主注入点完画面有变化 → 注入正常落地");
            }
        }
        if (host != null && host.alive()) {
            /* 宿主在就让它自己注入：进程内 injectInputEvent，几毫秒落地 */
            boolean ok = host.tap(x, y);
            if (ok) {
                r = "宿主注入";
            } else {
                /* 写不进去（socket 断了）或宿主刚死：这一下没点出去，重建宿主再补一次，
                   不能再像以前那样默默改成 shell 直点 —— 独立焦点屏上那条路不落地，等于没点。 */
                L("注入 tap(" + x + "," + y + ") → 宿主拒绝（这一下没点出去），宿主日志尾："
                        + hostLogTail(8));
                rebuildNow("宿主拒绝了注入");
                boolean ok2 = host != null && host.alive() && host.tap(x, y);
                r = ok2 ? "宿主注入（重建后补点成功）" : "没点成功（重建后仍拒绝）";
            }
            if (!hostAlive()) host = null;
        } else {
            try {
                r = "shell 直点（宿主没起来，独立焦点屏上不一定落地）："
                        + oneLine0(sh("input -d " + displayId + " tap " + x + " " + y));
            } catch (Throwable e) {
                r = "异常 " + e;
            }
        }
        L("注入 tap(" + x + "," + y + ") → " + (r == null || r.trim().isEmpty() ? "无输出" : r)
                + "，" + (System.currentTimeMillis() - t) + "ms");
        return r;
    }

    /** 绕开宿主、直接走 input 命令点一下（宿主注入被吞时用它对照） */
    public String tapAtShell(int x, int y) {
        if (displayId < 0) return "没建屏";
        long t = System.currentTimeMillis();
        String r;
        try {
            r = oneLine0(sh("input -d " + displayId + " tap " + x + " " + y));
        } catch (Throwable e) {
            r = "异常 " + e;
        }
        L("注入 tap(" + x + "," + y + ") → shell 直点"
                + (ShellPilotNote() ? "" : "") + "，"
                + (System.currentTimeMillis() - t) + "ms");
        return r;
    }

    private static boolean ShellPilotNote() { return false; }

    /** 一张图的便宜指纹：16x8 个采样点的亮度均值和方差，用来判断“画面到底有没有动” */
    public static int[] frameSign(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int[] out = new int[2];
        long sum = 0, sum2 = 0;
        int n = 0;
        for (int i = 0; i < 16; i++) {
            int bx = (int) ((i + 0.5) * w / 16);
            for (int j = 0; j < 8; j++) {
                int by = (int) ((j + 0.5) * h / 8);
                int c = b.getPixel(bx, by);
                int v = ((c >> 16 & 0xff) + (c >> 8 & 0xff) + (c & 0xff)) / 3;
                sum += v;
                sum2 += (long) v * v;
                n++;
            }
        }
        out[0] = (int) (sum / n);
        out[1] = (int) Math.sqrt(Math.max(0, sum2 / n - (sum / n) * (sum / n)));
        return out;
    }

    /** 往虚拟屏注入一次滑动 */
    public String swipeAt(int x1, int y1, int x2, int y2, int ms) {
        if (displayId < 0) return "没建屏";
        if (!hostAlive()) rebuildNow("滑动前发现宿主已失效");
        if (host != null && host.alive()) {
            if (host.swipe(x1, y1, x2, y2, ms)) return "宿主注入";
            L("滑动 → 宿主拒绝（这一下没划出去），宿主日志尾：" + hostLogTail(8));
            rebuildNow("宿主拒绝了滑动");
            if (host != null && host.alive() && host.swipe(x1, y1, x2, y2, ms))
                return "宿主注入（重建后补划成功）";
        }
        return "shell 直点（宿主没起来，独立焦点屏上不一定落地）："
                + oneLine0(sh("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms));
    }

    /** motionevent 能不能用：探一次就记下来，避免每次都白试一遍 */
    private Boolean mvOk = null;

    /**
     * 名单列表专用的一下滚动：按下 → 分步拖到终点 → 抬手前原地停 dwellMs → 抬手。
     * 停这一下的目的是让松手速度归零：游戏的列表是 Unity 的惯性滚动，一「甩」就会自己再滑一段，
     * 滑到列表头尾还会弹性回弹，实际位移就跟要的不一样了，可能跳过整屏行。
     * 速度归零就没有惯性和回弹，拖了多少就是多少。
     */
    public String scrollDrag(int x, int y1, int y2, int steps, int stepMs, int dwellMs) {
        if (displayId < 0) return "没建屏";
        if (!Boolean.FALSE.equals(mvOk)) {
            String r = oneLine0(sh("input -d " + displayId + " motionevent DOWN " + x + " " + y1));
            if (!badInject(r)) {
                boolean ok = true;
                for (int i = 1; i <= steps; i++) {
                    int y = y1 + (y2 - y1) * i / steps;
                    String m = oneLine0(sh("input -d " + displayId + " motionevent MOVE " + x + " " + y));
                    if (badInject(m)) {
                        ok = false;
                        oneLine0(sh("input -d " + displayId + " motionevent UP " + x + " " + y));
                        break;
                    }
                    quiet(stepMs);
                }
                if (ok) {
                    quiet(dwellMs);                                     /* 抬手前停住，速度归零 */
                    String u = oneLine0(sh("input -d " + displayId + " motionevent UP " + x + " " + y2));
                    ok = !badInject(u);
                }
                if (ok) {
                    if (mvOk == null) {
                        mvOk = Boolean.TRUE;
                        L("  motionevent 可用：滚动改成「分步拖 + 抬手前停 " + dwellMs + "ms」");
                    }
                    return "motionevent " + steps + " 步，抬手前停 " + dwellMs + "ms";
                }
                if (mvOk == null) {
                    mvOk = Boolean.FALSE;
                    L("  motionevent 不可用，滚动退回「慢速 swipe」（拉长时长压低松手速度）");
                }
            } else if (mvOk == null) {
                mvOk = Boolean.FALSE;
                L("  motionevent 不可用，滚动退回「慢速 swipe」（拉长时长压低松手速度）");
            }
        }
        return swipeAt(x, y1, x, y2, 850);   /* 850ms 走一段 → 松手速度约 600px/s，惯性很小 */
    }

    /**
     * 长按拖动：按下 → 原地按住 holdMs → 分 steps 步移到终点 → 抬手。
     * 游戏里的「拖拽换位」要求先按住不放，普通的 swipe 一按下就滑，容易被当成划屏。
     * 走 Android 11+ 的 input motionevent；这台机器不支持就退回 swipe，并在日志里说明。
     */
    public String dragAt(int x1, int y1, int x2, int y2, int holdMs, int steps, int stepMs) {
        return dragAtHold(x1, y1, x2, y2, holdMs, steps, stepMs, 0);
    }

    /**
     * 和 dragAt 一样，但走到终点先按住 endHoldMs 不抬手，之后才 UP。
     * 抬手那一刻手指速度≈0，列表不会带着惯性再滑一段：截到的每一屏都是停稳的，
     * 行位置前后屏能对上，比对 / 判到底才靠得住。翻列表页就用这一版。
     */
    public String dragAtHold(int x1, int y1, int x2, int y2, int holdMs, int steps, int stepMs,
                             int endHoldMs) {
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
            if (ok && endHoldMs > 0) quiet(endHoldMs);   /* 到位后原地按住，等画面彻底停住 */
            if (ok) {
                String u = oneLine0(sh("input -d " + displayId + " motionevent UP " + x2 + " " + y2));
                if (badInject(u)) { ok = false; L("  motionevent UP 失败：" + u); }
            }
        }
        if (!ok) {
            L("  motionevent 走不通，退回 swipe 一次性拖");
            r = oneLine0(sh("input -d " + displayId + " swipe " + x1 + " " + y1 + " " + x2 + " " + y2
                    + " " + (holdMs + steps * stepMs + Math.max(0, endHoldMs))));
        }
        L("注入 drag(" + x1 + "," + y1 + ")→(" + x2 + "," + y2 + ") 按住 " + holdMs
                + "ms " + (ok ? "分 " + steps + " 步·终点停 " + endHoldMs + "ms" : "swipe")
                + "，耗时 " + (System.currentTimeMillis() - t) + "ms");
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
        try { if (host != null) host.stop(); } catch (Throwable ignored) {}
        host = null;
        try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        if (frameThread != null) {
            frameThread.quitSafely();
            frameThread = null;
        }
        vd = null;
        reader = null;
        displayId = -1;
        injectCalibrated = false;   /* 新屏要重新校准，别沿用上一块屏的结论 */
        injectDead = false;         /* 「宿主注入被吞」的结论也只对那块屏成立 */
        previewPending.set(false);
    }
}