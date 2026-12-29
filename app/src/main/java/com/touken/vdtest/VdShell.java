package com.touken.vdtest;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import java.util.Arrays;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import android.os.Handler;
import android.os.SystemClock;
import android.os.Looper;
import android.view.Display;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.DataOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * Virtual-display host that runs as <b>shell</b> (uid 2000) instead of inside the app.
 *
 * Why a separate process: the display flags we need (TRUSTED / OWN_FOCUS /
 * OWN_DISPLAY_GROUP / ALWAYS_UNLOCKED / STEAL_TOP_FOCUS_DISABLED) are gated by the
 * signature permission ADD_TRUSTED_DISPLAY. A normal app can never get them, no matter
 * how the flags are tiered -- the create call is simply rejected. MaaMeow gets them
 * because its virtual-display code lives in a privileged app_process host, not because
 * of any special API trick (its DisplayManager wrapper calls the plain public method).
 *
 * The host only does two things: create the display with those flags, and stream raw
 * frames back to the app. Taps / wake / launch still go through shell commands from the
 * app, so every existing flow keeps its current behaviour.
 *
 * Protocol (one client, unix abstract socket):
 *   host -> "L <text>\n"          log lines, until the banner
 *   host -> "B <id> <w> <h> <flags> <tier> <ownFocus>\n"
 *   host -> int seq, long ts, w*h*4 bytes RGBA   (repeated, ~12 fps)
 *   app  -> "Q\n"                 quit
 */
public final class VdShell {

    /* Hidden virtual-display bits. Only a trusted (shell) caller gets them accepted. */
    private static final int F_SUPPORTS_TOUCH = 1 << 6;
    private static final int F_DESTROY_CONTENT = 1 << 8;
    private static final int F_TRUSTED = 1 << 10;
    private static final int F_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int F_ALWAYS_UNLOCKED = 1 << 12;
    private static final int F_TOUCH_FEEDBACK_OFF = 1 << 13;
    private static final int F_OWN_FOCUS = 1 << 14;
    private static final int F_DEVICE_DISPLAY_GROUP = 1 << 15;
    private static final int F_NO_STEAL_TOP_FOCUS = 1 << 16;

    /* Display.getFlags() reports a different bit for "this display owns its focus". */
    private static final int DF_OWN_DISPLAY_GROUP = 1 << 7;
    private static final int DF_OWN_FOCUS = 1 << 11;

    private static final int FRAME_MS = 80;   /* 12 fps, same cap as the app side */

    private static DataOutputStream out;
    private static int frameW = 2772, frameH = 1280;
    private static int dispId = -1;
    private static Object inputManager;
    private static Method injectEvent;
    private static Method setDisplayId;
    private static long lastFrameAt = 0;
    private static int seq = 0;

    private VdShell() {
    }

    public static void main(String[] args) {
        String token = null;
        int w = 2772, h = 1280, dpi = 512, port = 0;
        for (String a : args) {
            if (a.startsWith("--token=")) token = a.substring(8);
            else if (a.startsWith("--w=")) w = parseInt(a.substring(4), w);
            else if (a.startsWith("--h=")) h = parseInt(a.substring(4), h);
            else if (a.startsWith("--dpi=")) dpi = parseInt(a.substring(6), dpi);
            else if (a.startsWith("--port=")) port = parseInt(a.substring(7), 0);
        }
        if (port <= 0) {
            System.err.println("no --port given");
            System.exit(2);
        }
        frameW = w;
        frameH = h;

        if (Looper.getMainLooper() == null) Looper.prepareMainLooper();

        try {
            start(port, w, h, dpi);
        } catch (Throwable t) {
            System.err.println("host failed: " + t);
            System.exit(3);
            return;
        }
        Looper.loop();
        System.exit(0);
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return def; }
    }

    /**
     * 把虚拟屏的色彩模式钉成 sRGB。
     *
     * 现象：虚拟屏里游戏的场景层（GL）整片发蓝紫，白袍变电蓝，但游戏自己的 2D UI 白字
     * 依旧正常。这不是游戏夜间配色，而是这块屏在用宽色域/HDR 空间合成场景层，而我们
     * 的 ImageReader 是 8bit sRGB，读回来就成了蓝色滤镜。这里把显示的模式请求成
     * COLOR_MODE_SRGB，让 SurfaceFlinger 在 sRGB 里合成，取帧就不再偏色。
     * 同时把「改之前/之后」的模式和系统支持列表打进日志，方便真机取证。
     */
    /* 建屏（B）之前要发的文本先攒在这里；B 之后 socket 只走二进制帧 */
    private static final java.util.ArrayList<String> PRE = new java.util.ArrayList<>();
    private static volatile boolean handshakeDone = false;
    private static volatile DataOutputStream outRef;

    /** 诊断文本：B 之前攒着，B 之后只写宿主日志文件，绝不污染帧流 */
    private static void line(String s) {
        if (!handshakeDone) { PRE.add(s); return; }
        System.err.println(s);
    }

    private static void flushPre() throws Exception {
        for (String p : PRE) sendLine(p);
        PRE.clear();
    }

    private static void forceSrgb(Display d) {
        /* getColorMode / getSupportedColorModes / requestColorMode 全是 @hide，
           编译用的 android.jar 里没有，只能整体走反射。 */
        line("L color: before mode=" + callInt(d, "getColorMode")
                + " supported=" + callInts(d, "getSupportedColorModes"));
        boolean ok = false;
        try {
            Object r = call(d, "requestColorMode", new Class<?>[]{int.class}, new Object[]{4 /* SRGB */});
            ok = true;
            line("L color: requestColorMode(SRGB) -> " + r);
        } catch (Throwable t) {
            line("L color: requestColorMode(SRGB) failed " + t.getClass().getSimpleName());
        }
        if (!ok) {
            try {
                Object r = call(d, "requestColorMode", new Class<?>[]{int.class}, new Object[]{0 /* DEFAULT */});
                line("L color: requestColorMode(DEFAULT) -> " + r);
            } catch (Throwable t) {
                line("L color: requestColorMode(DEFAULT) failed " + t.getClass().getSimpleName());
            }
        }
        line("L color: after mode=" + callInt(d, "getColorMode"));
    }

    private static Object call(Object o, String name, Class<?>[] sig, Object[] args) throws Exception {
        Method m = o.getClass().getMethod(name, sig);
        m.setAccessible(true);
        return m.invoke(o, args);
    }

    private static int callInt(Object o, String name) {
        try { return ((Number) call(o, name, new Class<?>[0], new Object[0])).intValue(); }
        catch (Throwable t) { return -1; }
    }

    private static String callInts(Object o, String name) {
        try { return Arrays.toString((int[]) call(o, name, new Class<?>[0], new Object[0])); }
        catch (Throwable t) { return "n/a(" + t.getClass().getSimpleName() + ")"; }
    }

    private static void start(int port, int w, int h, int dpi) throws Exception {
        Context ctx = shellContext();
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        Surface surface = reader.getSurface();

        /* DisplayManager(Context) is hidden from the SDK; in a non-app process the
           reflection below is not policed, which is the whole point of hosting here. */
        java.lang.reflect.Constructor<DisplayManager> ctor =
                DisplayManager.class.getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        DisplayManager dm = ctor.newInstance(ctx);
        int base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
        int common = base | F_SUPPORTS_TOUCH | F_DESTROY_CONTENT | F_TOUCH_FEEDBACK_OFF;
        int full = common | F_TRUSTED | F_OWN_DISPLAY_GROUP | F_ALWAYS_UNLOCKED
                | F_OWN_FOCUS | F_DEVICE_DISPLAY_GROUP | F_NO_STEAL_TOP_FOCUS;
        /* Try the full set first, then drop the pieces a ROM is most likely to refuse,
           one at a time, so the worst case is still a working display. */
        int[] tiers = new int[]{
                full,
                full & ~F_TRUSTED,
                full & ~F_TRUSTED & ~F_DEVICE_DISPLAY_GROUP,
                common | F_OWN_FOCUS,
                common,
                base
        };
        VirtualDisplay vd = null;
        int used = -1;
        String why = "";
        for (int i = 0; i < tiers.length && vd == null; i++) {
            try {
                vd = dm.createVirtualDisplay("touken-vd", w, h, dpi, surface, tiers[i], null, null);
                if (vd != null) used = i;
            } catch (Throwable t) {
                why = why + "|tier" + i + ":" + t.getClass().getSimpleName();
            }
        }
        if (vd == null) {
            System.err.println("createVirtualDisplay rejected at every tier" + why);
            System.exit(4);
            return;
        }
        int id = vd.getDisplay().getDisplayId();
        dispId = id;
        boolean injectReady = initInject(ctx);
        int eff = vd.getDisplay().getFlags();
        boolean ownFocus = (eff & DF_OWN_FOCUS) != 0;

        /* Loopback TCP, not a unix socket: SELinux denies an app connecting to an abstract
           socket owned by the shell domain (that is what made the host look "down"). */
        ServerSocket server = new ServerSocket(port, 2, InetAddress.getByName("127.0.0.1"));
        Socket client = server.accept();
        out = new DataOutputStream(client.getOutputStream());
        sendLine("L host up, uid=" + android.os.Process.myUid()
                + " sdk=" + android.os.Build.VERSION.SDK_INT);
        sendLine("L display id=" + id + " size=" + w + "x" + h + " dpi=" + dpi
                + " flags=0x" + Integer.toHexString(tiers[used]) + " (tier " + used + ")"
                + (why.isEmpty() ? "" : " rejected:" + why));
        sendLine("L display flags=0x" + Integer.toHexString(eff)
                + " ownFocus=" + (ownFocus ? "yes" : "no")
                + " inject=" + (injectReady ? "in-host" : "unavailable"));
        /* 帧流一开始，socket 上就只能有二进制帧：任何一行文本混进去都会把字节流顶歪，
           表现就是画面偏色（RGBA 通道被轮转）+ 右边被裁一圈。所以下面这些诊断/颜色/
           电源的文本全部先攒进 PRE，等 B 之前一次性发完。 */
        forceSrgb(vd.getDisplay());
        initPower(ctx);
        flushPre();
        sendLine("B " + id + " " + w + " " + h + " " + tiers[used] + " " + used
                + " " + (ownFocus ? 1 : 0));
        handshakeDone = true;
        /* 独享电源组：这块屏的开关由系统单独管，必须自己续命 */
        powerKeepAlive(id, (eff & DF_OWN_DISPLAY_GROUP) != 0);

        /* Command reader: only "Q" matters, quitting takes the display down with it. */
        final Socket c = client;
        Thread cmd = new Thread(() -> {
            try {
                InputStream in = c.getInputStream();
                StringBuilder sb = new StringBuilder();
                int b;
                while ((b = in.read()) > 0) {
                    if (b == '\n') {
                        String line = sb.toString().trim();
                        sb.setLength(0);
                        if (line.equals("Q")) { powerRun = false; break; }
                        if (line.startsWith("T ") || line.startsWith("S ")) command(line);
                    } else if (b != '\r') {
                        sb.append((char) b);
                    }
                }
            } catch (Throwable ignored) {
            }
            try { c.close(); } catch (Throwable ignored) {}
            System.exit(0);
        }, "vd-cmd");
        cmd.setDaemon(true);
        cmd.start();

        /* Frame pump on its own looper: 12 fps cap, raw RGBA straight to the socket. */
        Thread pump = new Thread(() -> {
            Looper.prepare();
            Handler handler = new Handler();
            final byte[] frameBuf = new byte[w * h * 4];
            reader.setOnImageAvailableListener(r -> {
                Image img = null;
                try {
                    img = r.acquireLatestImage();
                    if (img == null) return;
                    long now = System.currentTimeMillis();
                    if (now - lastFrameAt < FRAME_MS) return;
                    lastFrameAt = now;

                    Image.Plane plane = img.getPlanes()[0];
                    ByteBuffer buf = plane.getBuffer();
                    buf.rewind();
                    int rowStride = plane.getRowStride();
                    int rowBytes = w * 4;
                    if (rowStride == rowBytes) {
                        buf.get(frameBuf, 0, rowBytes * h);
                    } else {
                        for (int y = 0; y < h; y++) {
                            buf.position(y * rowStride);
                            buf.get(frameBuf, y * rowBytes, rowBytes);
                        }
                    }
                    synchronized (VdShell.class) {
                        out.writeInt(seq++);
                        out.writeLong(System.currentTimeMillis());
                        out.write(frameBuf, 0, frameBuf.length);
                        out.flush();
                    }
                } catch (Throwable t) {
                    System.exit(5);   /* client gone or socket broken: tear down */
                } finally {
                    if (img != null) try { img.close(); } catch (Throwable ignored) {}
                }
            }, handler);
            Looper.loop();
        }, "vd-frames");
        pump.setDaemon(true);
        pump.start();
    }


    /** 宿主内注入：InputManager.injectInputEvent，事件上先钉住 displayId 再发
        （不钉 displayId 的话系统会按「当前焦点屏」路由，这正是抢键盘的来源） */
    private static boolean initInject(Context ctx) {
        try {
            Class<?> im = Class.forName("android.hardware.input.InputManager");
            Object m = null;
            try { m = ctx.getSystemService(im); } catch (Throwable ignored) {}
            if (m == null) {
                Method get = im.getDeclaredMethod("getInstance");
                get.setAccessible(true);
                m = get.invoke(null);
            }
            if (m == null) return false;
            inputManager = m;
            injectEvent = im.getMethod("injectInputEvent", InputEvent.class, int.class);
            injectEvent.setAccessible(true);
            Method set = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
            set.setAccessible(true);
            setDisplayId = set;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean inject(InputEvent e, int mode) {
        try {
            if (setDisplayId != null) setDisplayId.invoke(e, dispId);
            Object r = injectEvent.invoke(inputManager, e, mode);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final int SRCTOUCH = 4098; /* InputDevice.SOURCE_TOUCHSCREEN */

    /** 照 MaaMeow 的造法：显式 pointerProperties/pointerCoords，source 用触摸屏。
        用 MotionEvent.obtain(down,event,action,x,y,meta) 那种简写造出来的事件 source=0，
        有些机型/系统直接当非法事件丢掉（点击"成功"但游戏没反应就是这个味道）。 */
    private static MotionEvent touch(int action, int x, int y, long down, long at) {
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[1];
        pp[0] = new MotionEvent.PointerProperties();
        pp[0].id = 0;
        pp[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[1];
        pc[0] = new MotionEvent.PointerCoords();
        pc[0].x = Math.max(0, x);
        pc[0].y = Math.max(0, y);
        pc[0].pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        pc[0].size = 1f;
        return MotionEvent.obtain(down, at, action, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, SRCTOUCH, 0);
    }

    private static void command(String line) {
        try {
            String[] p = line.substring(2).trim().split("\\s+");
            if (line.charAt(0) == 'T') {
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]);
                long now = SystemClock.uptimeMillis();
                MotionEvent d = touch(MotionEvent.ACTION_DOWN, x, y, now, now);
                MotionEvent u = touch(MotionEvent.ACTION_UP, x, y, now, now + 40);
                boolean a = inject(d, 1);
                boolean b = inject(u, 1);
                d.recycle();
                u.recycle();
                if (!(a && b)) line("L inject tap failed at " + x + "," + y);
                return;
            }
            int x1 = Integer.parseInt(p[0]), y1 = Integer.parseInt(p[1]);
            int x2 = Integer.parseInt(p[2]), y2 = Integer.parseInt(p[3]);
            int ms = Integer.parseInt(p[4]);
            int steps = Math.max(6, Math.min(30, ms / 16));
            long t0 = SystemClock.uptimeMillis();
            MotionEvent d = touch(MotionEvent.ACTION_DOWN, x1, y1, t0, t0);
            inject(d, 1);
            d.recycle();
            for (int i = 1; i <= steps; i++) {
                int x = x1 + (x2 - x1) * i / steps;
                int y = y1 + (y2 - y1) * i / steps;
                long at = t0 + (long) ms * i / steps;
                while (SystemClock.uptimeMillis() < at) Thread.sleep(4);
                MotionEvent m = touch(MotionEvent.ACTION_MOVE, x, y, t0, at);
                inject(m, 1);
                m.recycle();
            }
            long tEnd = Math.max(t0 + ms, SystemClock.uptimeMillis());
            MotionEvent u = touch(MotionEvent.ACTION_UP, x2, y2, t0, tEnd);
            inject(u, 1);
            u.recycle();
        } catch (Throwable t) {
            // a malformed command must never take the host down
        }
    }

    private static void sendLine(String s) throws Exception {
        out.write((s + "\n").getBytes("UTF-8"));
        out.flush();
    }

    /* ===== 电源续命 =====
       MaaMeow 的 PowerController 做两件事：每 4 秒 userActivity(displayId)（把这块屏的活动时间
       往前推，别让它判定无人使用），以及这块屏的电源组睡着时按屏唤醒（SDK 36+ 才能按屏点亮）。
       不做这一步，独立电源组的虚拟屏会自己进 POLICY_DIM/OFF：画面停在最后一帧、点击也进不去，
       表现就是「游戏起不来、一直在原地」。这里按同样节奏跑一条守护线程。 */
    private static volatile boolean powerRun = false;
    private static Object pmObj;
    private static java.lang.reflect.Method mUserActivityDisplay, mUserActivityGlobal;
    private static java.lang.reflect.Method mWakeUpDisplay, mWakeUpGlobal;
    private static java.lang.reflect.Method mIsScreenOnDisplay;

    private static void initPower(Context ctx) {
        try {
            Object th = null;
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                java.lang.reflect.Method cur = at.getDeclaredMethod("currentActivityThread");
                cur.setAccessible(true);
                th = cur.invoke(null);
            } catch (Throwable ignored) {
            }
            Context base = ctx;
            if (th != null) {
                try {
                    java.lang.reflect.Method sm = th.getClass().getDeclaredMethod("systemMain");
                    sm.setAccessible(true);
                    base = (Context) sm.invoke(th);
                } catch (Throwable ignored) {
                }
            }
            pmObj = base.getSystemService("power");
            if (pmObj == null) return;
            Class<?> pc = Class.forName("android.os.PowerManager");
            mUserActivityDisplay = find(pc, "userActivity", int.class, long.class, int.class, int.class);
            mUserActivityGlobal = find(pc, "userActivity", long.class, int.class, int.class);
            mWakeUpDisplay = find(pc, "wakeUp", long.class, String.class, int.class);
            mWakeUpGlobal = find(pc, "wakeUp", long.class, String.class);
            mIsScreenOnDisplay = find(pc, "isScreenOn", int.class);
            say("L 电源续命就绪：userActivity(display)=" + (mUserActivityDisplay != null)
                    + " userActivity(global)=" + (mUserActivityGlobal != null)
                    + " wakeUp(display)=" + (mWakeUpDisplay != null)
                    + " wakeUp(global)=" + (mWakeUpGlobal != null));
        } catch (Throwable t) {
            say("L 电源续命初始化失败：" + t);
        }
    }

    /** sendLine 会抛 IOException，续命线程里只记不炸 */
    private static void say(String text) {
        line(text);
    }

    private static java.lang.reflect.Method find(Class<?> c, String name, Class<?>... ps) {
        try {
            java.lang.reflect.Method m = c.getDeclaredMethod(name, ps);
            m.setAccessible(true);
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean userActivity(int id, boolean ownGroup) {
        long now = SystemClock.uptimeMillis();
        try {
            /* 只走「按屏」这条路。全局 userActivity 是整机活动：一旦调下去，
               主屏的自动熄屏计时会被顶掉 —— 手机就一直亮着（用户说的「待机被搞成常亮」）。 */
            if (mUserActivityDisplay != null) {
                mUserActivityDisplay.invoke(pmObj, id, now, 0, 0);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean awakeOk(int id) {
        try {
            if (mIsScreenOnDisplay != null) {
                Object r = mIsScreenOnDisplay.invoke(pmObj, id);
                return !(r instanceof Boolean) || (Boolean) r;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static boolean wakeDisplay(int id) {
        try {
            if (mWakeUpDisplay != null) {
                mWakeUpDisplay.invoke(pmObj, SystemClock.uptimeMillis(), "autotr", id);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void powerKeepAlive(int id, boolean ownGroup) {
        /* 续命只对「真正独立电源组」的虚拟屏才成立。
           这块屏要是和主屏共用一个电源组，续命等于每 4 秒替主屏记一次活动 →
           主屏永远不到自动熄屏时间，用户看到的「待机变常亮」就是这么来的。 */
        if (id <= 0) { line("L 电源续命：display id=" + id + " 不是虚拟屏，跳过续命"); return; }
        if (!ownGroup) {
            line("L 电源续命：这块屏没有独立电源组（与主屏共用）→ 不续命，"
                    + "宁可让屏先停一会儿也不点主屏（防手机待机常亮）");
            return;
        }
        powerRun = true;
        Thread t = new Thread(() -> {
            int tick = 0;
            boolean said = false;
            while (powerRun) {
                boolean ok = userActivity(id, ownGroup);
                if (tick == 0 && !said) {
                    said = true;
                    say("L 电源续命第一拍：userActivity " + (ok ? "已生效" : "没生效（方法缺失）")
                            + "，独立电源组=" + ownGroup);
                }
                if (tick > 0 && tick % 3 == 0 && !awakeOk(id)) {
                    boolean woke = wakeDisplay(id);   /* 带 displayId：只唤这块屏，不点主屏 */
                    say("L 屏 " + id + " 睡着了 → 按屏唤醒 " + (woke ? "ok" : "失败"));
                }
                tick++;
                try {
                    Thread.sleep(4000);
                } catch (Throwable ignored) {
                    break;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** A Context good enough for DisplayManager: system context with shell identity. */
    private static Context shellContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Method current = at.getDeclaredMethod("currentActivityThread");
        Object thread = current.invoke(null);
        if (thread == null) {
            Method systemMain = at.getDeclaredMethod("systemMain");
            thread = systemMain.invoke(null);
        }
        Method getSystemContext = at.getDeclaredMethod("getSystemContext");
        Context base = (Context) getSystemContext.invoke(thread);
        if (base == null) throw new IllegalStateException("no system context");
        return new HostContext(base);
    }

    private static final class HostContext extends ContextWrapper {
        HostContext(Context base) { super(base); }

        @Override
        public String getPackageName() { return "com.android.shell"; }

        @Override
        public String getOpPackageName() { return "com.android.shell"; }

        @Override
        public int checkCallingPermission(String permission) {
            return PackageManager.PERMISSION_GRANTED;
        }

        @Override
        public int checkPermission(String permission, int pid, int uid) {
            return PackageManager.PERMISSION_GRANTED;
        }
    }
}
