package com.touken.vdtest;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.Looper;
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
    private static final int DF_OWN_FOCUS = 1 << 11;

    private static final int FRAME_MS = 80;   /* 12 fps, same cap as the app side */

    private static DataOutputStream out;
    private static int frameW = 2772, frameH = 1280;
    private static long lastFrameAt = 0;
    private static int seq = 0;

    private VdShell() {
    }

    public static void main(String[] args) {
        String token = null;
        int w = 2772, h = 1280, dpi = 512;
        for (String a : args) {
            if (a.startsWith("--token=")) token = a.substring(8);
            else if (a.startsWith("--w=")) w = parseInt(a.substring(4), w);
            else if (a.startsWith("--h=")) h = parseInt(a.substring(4), h);
            else if (a.startsWith("--dpi=")) dpi = parseInt(a.substring(6), dpi);
        }
        if (token == null || token.isEmpty()) {
            System.err.println("no --token given");
            System.exit(2);
        }
        frameW = w;
        frameH = h;

        if (Looper.getMainLooper() == null) Looper.prepareMainLooper();

        try {
            start(token, w, h, dpi);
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

    private static void start(String token, int w, int h, int dpi) throws Exception {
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
        int eff = vd.getDisplay().getFlags();
        boolean ownFocus = (eff & DF_OWN_FOCUS) != 0;

        /* Hold the client. The app retries the connect, so a small backlog is fine. */
        LocalServerSocket server = new LocalServerSocket(token);
        LocalSocket client = server.accept();
        out = new DataOutputStream(client.getOutputStream());
        sendLine("L host up, uid=" + android.os.Process.myUid()
                + " sdk=" + android.os.Build.VERSION.SDK_INT);
        sendLine("L display id=" + id + " size=" + w + "x" + h + " dpi=" + dpi
                + " flags=0x" + Integer.toHexString(tiers[used]) + " (tier " + used + ")"
                + (why.isEmpty() ? "" : " rejected:" + why));
        sendLine("L display flags=0x" + Integer.toHexString(eff)
                + " ownFocus=" + (ownFocus ? "yes" : "no"));
        sendLine("B " + id + " " + w + " " + h + " " + tiers[used] + " " + used
                + " " + (ownFocus ? 1 : 0));

        /* Command reader: only "Q" matters, quitting takes the display down with it. */
        final LocalSocket c = client;
        Thread cmd = new Thread(() -> {
            try {
                InputStream in = c.getInputStream();
                StringBuilder sb = new StringBuilder();
                int b;
                while ((b = in.read()) > 0) {
                    if (b == '\n') {
                        if (sb.toString().trim().equals("Q")) break;
                        sb.setLength(0);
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

    private static void sendLine(String s) throws Exception {
        out.write((s + "\n").getBytes("UTF-8"));
        out.flush();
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
