package com.touken.vdtest;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;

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

    private static final String SOCKET = "autotr_vd_sock";
    private static final String HOST_LOG = "/data/local/tmp/autotr_vd.log";

    final int displayId;
    final int width;
    final int height;
    final int flags;
    final int tier;
    final boolean ownFocus;

    private final LocalSocket sock;
    private final DataInputStream in;
    private final OutputStream out;
    private final Thread pump;
    private volatile boolean alive = true;

    private final VdCore core;

    private VdHostClient(VdCore core, LocalSocket sock, InputStream raw, OutputStream out,
                         int displayId, int width, int height, int flags, int tier,
                         boolean ownFocus) throws IOException {
        this.core = core;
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

            /* app_process 需要 boot classpath / 数据目录；Shizuku 的 shell 环境里通常有，
               但环境被裁过时就会缺，所以先取一次再显式带上，避免宿主静默起不来。 */
            String bp = core.sh("printf %s \"$BOOTCLASSPATH\"");
            if (bp.startsWith("[0] ")) bp = bp.substring(4).trim();
            else if (bp.startsWith("[0]")) bp = bp.substring(3).trim();
            if (bp.contains("ERR:") || bp.contains(" ")) bp = "";
            String env = "export ANDROID_ROOT=/system; export ANDROID_DATA=/data;"
                    + (bp.isEmpty() || bp.contains(" ") ? "" : " export BOOTCLASSPATH=" + bp + ";");

            String cls = VdShell.class.getName();
            String prog = "/system/bin/app_process /system/bin --nice-name=autotr_vd " + cls
                    + " --token=" + SOCKET + " --w=" + w + " --h=" + h + " --dpi=" + dpi;
            /* setsid 让它脱离这次 shell 的会话，外层 sh 退出、甚至被 kill 都不会带走它 */
            String cmd = env + " export CLASSPATH=" + act.getPackageCodePath()
                    + "; (setsid " + prog + " </dev/null >>" + HOST_LOG + " 2>&1 &)";
            String spawned = core.sh(cmd);
            core.L("提权宿主已拉起：" + spawned);

            long deadline = System.currentTimeMillis() + 6000;
            IOException last = null;
            while (System.currentTimeMillis() < deadline) {
                LocalSocket s = null;
                try {
                    s = new LocalSocket();
                    s.connect(new LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.ABSTRACT));
                    s.setSoTimeout(4000);
                    InputStream raw = s.getInputStream();
                    OutputStream o = s.getOutputStream();
                    int[] b = new int[]{-1, -1, -1, -1, -1};
                    boolean own = false;
                    /* Host talks first: log lines then a banner. Read byte-wise so the
                       binary frame stream after the banner is not consumed by a buffer. */
                    for (String line = readLine(raw); line != null; line = readLine(raw)) {
                        if (line.startsWith("L ")) {
                            core.L("宿主 " + line.substring(2));
                        } else if (line.startsWith("B ")) {
                            String[] p = line.substring(2).trim().split(" ");
                            b[0] = Integer.parseInt(p[0]);   /* display id */
                            b[1] = Integer.parseInt(p[1]);   /* width */
                            b[2] = Integer.parseInt(p[2]);   /* height */
                            b[3] = Integer.parseInt(p[3]);   /* flags */
                            b[4] = Integer.parseInt(p[4]);   /* tier */
                            own = p.length > 5 && p[5].equals("1");
                            VdHostClient c = new VdHostClient(core, s, raw, o, b[0], b[1], b[2], b[3], b[4], own);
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
                    try { Thread.sleep(200); } catch (Throwable ignored) {}
                }
            }
            core.L("提权宿主没起来（" + last + "），看宿主日志：");
            core.L(core.sh("tail -n 15 " + HOST_LOG).trim());
            return null;
        } catch (Throwable t) {
            core.L("拉起提权宿主出错：" + t);
            return null;
        }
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
    }
}
