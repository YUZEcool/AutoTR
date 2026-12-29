package com.touken.vdtest;

import android.content.Context;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * App-side client for {@link VdShell}.
 *
 * Starts the privileged host through Shizuku, reads its banner, then streams raw frames
 * back into the shared frame pipeline ({@link VdCore#pushRawFrame}). If the host cannot
 * be started (Shizuku gone, ROM blocks app_process, ...) the caller falls back to the
 * old in-app display, so nothing that already worked stops working.
 */
final class VdHostClient {

    private static final String HOST_LOG = "/data/local/tmp/autotr_vd.log";

    final int displayId;
    final int width;
    final int height;
    final int flags;
    final int tier;
    final boolean ownFocus;

    private final Socket sock;
    private final Process proc;
    private final DataInputStream in;
    private final OutputStream out;
    private final Thread pump;
    private volatile boolean alive = true;

    private final VdCore core;

    private VdHostClient(VdCore core, Process proc, Socket sock, InputStream raw, OutputStream out,
                         int displayId, int width, int height, int flags, int tier,
                         boolean ownFocus) throws IOException {
        this.core = core;
        this.proc = proc;
        this.sock = sock;
        this.in = new DataInputStream(raw);
        this.out = out;
        this.displayId = displayId;
        this.width = width;
        this.height = height;
        this.flags = flags;
        this.tier = tier;
        this.ownFocus = ownFocus;
        this.pump = new Thread(this::readLoop, "vd-host-frames");
        this.pump.setDaemon(true);
    }

    /**
     * Try to bring the host up. Returns null (and logs why) when it does not answer.
     */
    static VdHostClient start(VdCore core, Context act, int w, int h, int dpi) {
        if (act == null) return null;
        try {
            core.sh("pkill -f autotr_vd; rm -f " + HOST_LOG);

            int port = freePort();
            if (port <= 0) {
                core.L("提权宿主：找不到可用端口");
                return null;
            }

            String bp = core.sh("printf %s \"$BOOTCLASSPATH\"");
            if (bp.startsWith("[0] ")) bp = bp.substring(4).trim();
            else if (bp.startsWith("[0]")) bp = bp.substring(3).trim();
            if (bp.contains("ERR:") || bp.contains(" ")) bp = "";
            String env = "export ANDROID_ROOT=/system; export ANDROID_DATA=/data;"
                    + (bp.isEmpty() ? "" : " export BOOTCLASSPATH=" + bp + ";");

            String cls = VdShell.class.getName();
            /* exec 让这条 sh 直接变成宿主进程：拿到的 Process 就是宿主本身，
               外层 shell 不会中途退出，也不会把子进程带走。 */
            String cmd = env + " export CLASSPATH=" + act.getPackageCodePath()
                    + "; exec /system/bin/app_process /system/bin --nice-name=autotr_vd " + cls
                    + " --port=" + port + " --w=" + w + " --h=" + h + " --dpi=" + dpi
                    + " </dev/null >>" + HOST_LOG + " 2>&1";
            Process proc = core.shHold(cmd);
            if (proc == null) {
                core.L("提权宿主：Shizuku 不肯给进程");
                return null;
            }
            core.L("提权宿主已拉起 pid=" + pidOf(proc) + " 端口=" + port);

            long deadline = System.currentTimeMillis() + 6000;
            IOException last = null;
            while (System.currentTimeMillis() < deadline) {
                Socket s = null;
                try {
                    s = new Socket(InetAddress.getByName("127.0.0.1"), port);
                    s.setSoTimeout(4000);
                    InputStream raw = s.getInputStream();
                    OutputStream o = s.getOutputStream();
                    for (String line = readLine(raw); line != null; line = readLine(raw)) {
                        if (line.startsWith("L ")) {
                            core.L("宿主 " + line.substring(2));
                        } else if (line.startsWith("B ")) {
                            String[] p = line.substring(2).trim().split(" ");
                            boolean own = p.length > 5 && p[5].equals("1");
                            VdHostClient c = new VdHostClient(core, proc, s, raw, o,
                                    Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                                    Integer.parseInt(p[3]), Integer.parseInt(p[4]), own);
                            s.setSoTimeout(0);
                            c.pump.start();
                            return c;
                        }
                    }
                    try { s.close(); } catch (Throwable ignored) {}
                    last = new IOException("宿主没给 banner 就断开了");
                } catch (IOException e) {
                    last = e;
                    if (s != null) try { s.close(); } catch (Throwable ignored) {}
                    if (!procAlive(proc)) break;
                    try { Thread.sleep(300); } catch (Throwable ignored) {}
                }
            }
            core.L("提权宿主没起来（" + last + "），宿主进程还活着=" + procAlive(proc) + "，日志：");
            core.L(core.sh("tail -n 20 " + HOST_LOG + " 2>&1").trim());
            try { proc.destroy(); } catch (Throwable ignored) {}
            return null;
        } catch (Throwable t) {
            core.L("拉起提权宿主出错：" + t);
            return null;
        }
    }

    private static int freePort() {
        for (int i = 0; i < 20; i++) {
            try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                return probe.getLocalPort();
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    private static boolean procAlive(Process p) {
        try { p.exitValue(); return false; } catch (Throwable t) { return true; }
    }

    private static int pidOf(Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Throwable t) { return -1; }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = in.read()) >= 0) {
            if (ch == '\n') return sb.toString();
            if (ch != '\r') sb.append((char) ch);
            if (sb.length() > 512) return sb.toString();
        }
        return null;
    }

    private void readLoop() {
        byte[] buf = new byte[width * height * 4];
        ByteBuffer bb = ByteBuffer.wrap(buf);
        try {
            while (alive) {
                in.readInt();               /* seq, unused */
                long ts = in.readLong();    /* host capture time */
                in.readFully(buf, 0, buf.length);
                bb.position(0);
                core.pushRawFrame(bb, width, height, ts);
            }
        } catch (Throwable t) {
            if (alive) core.L("宿主帧流断了：" + t);
        } finally {
            alive = false;
        }
    }

    boolean alive() { return alive; }

    /** 让宿主自己注入一次点击：省掉每次拉起 shell 进程的 100-200ms */
    boolean tap(int x, int y) { return cmd("T " + x + " " + y); }

    boolean swipe(int x1, int y1, int x2, int y2, int ms) {
        return cmd("S " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + ms);
    }

    private synchronized boolean cmd(String line) {
        if (!alive) return false;
        try {
            out.write((line + "\n").getBytes("UTF-8"));
            out.flush();
            return true;
        } catch (Throwable t) {
            alive = false;
            return false;
        }
    }

    void stop() {
        alive = false;
        try { out.write("Q\n".getBytes("UTF-8")); out.flush(); } catch (Throwable ignored) {}
        try { sock.close(); } catch (Throwable ignored) {}
        try { proc.destroy(); } catch (Throwable ignored) {}
    }
}
