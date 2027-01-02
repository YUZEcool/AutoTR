package com.touken.vdtest;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.os.Build;
import android.os.IBinder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 常驻服务：虚拟屏活在这里，这样 App 退到后台、锁屏都不会把屏释放掉。
 * 同时开一个本机端口 127.0.0.1:12345 给外面的脚本取图 / 点击：
 *   GET /shot          返回当前帧的 PNG
 *   GET /info          返回 displayId / 帧计数 / 尺寸
 *   GET /tap?x=..&y=.. 往虚拟屏注入一次点击
 *   GET /log           返回日志文本
 */
public class VdService extends Service {

    /** 字号锁死：系统把字体调大 / 调粗时，这页里的字一律按原大小排，避免版式被挤坏 */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(FontFix.wrap(base));
    }


    public static final int PORT = 12345;
    private static final String CH = "vd";

    /** 全局单例，Activity 直接取用 */
    public static VdCore core;
    public static volatile boolean running = false;

    private static final StringBuilder ALL = new StringBuilder();

    public interface Sink { void line(String s); }
    /** 界面镜像：Activity 设进来，日志同时显示在屏幕上 */
    public static volatile Sink SINK;

    /** 保证 core 存在（Activity 起动后立刻拿到同一个实例） */
    public static synchronized VdCore init(android.content.Context c) {
        if (core == null) core = new VdCore(c, VdService::logS);
        return core;
    }

    private android.os.PowerManager.WakeLock wl;
    private long lockAt = 0;      /* 上一次拿唤醒锁的时间：循环不限时，锁要在到期前续 */

    static volatile VdService INSTANCE;   /* 遮罩页要拿它取服务实例 */
    private static final java.util.List<String> PENDING = new java.util.ArrayList<>();

    /** 静态日志入口：服务还没起来时先缓存 */
    public static void logS(String s) {
        VdService i = INSTANCE;
        if (i != null) { i.log(s); return; }
        synchronized (PENDING) { PENDING.add(s); }
    }

    public static String dump() { return ALL.toString(); }

    /**
     * 「清除所有日志」用：把内存里的日志缓冲和 App 私有目录那份 运行日志.txt 一起清掉。
     * 只删 OUT_DIR/log 是不够的 —— 内存 ALL 还在，且私有目录那份会被下一次 log() 重新 publish 回去，
     * 所以用户清完会看到旧日志又回来了。
     */
    public static synchronized void clearAllLogs() {
        ALL.setLength(0);
        /* 调试取证一起清：debug/ 下都是排查用的临时文件，用户清日志就是"这些别留了" */
        try { clearTree(new java.io.File(VdCore.shotDir())); } catch (Throwable ignored) {}
        VdService i = INSTANCE;
        if (i == null) return;
        try {
            java.io.File f = new java.io.File(i.getExternalFilesDir(null), "运行日志.txt");
            if (f.exists() && !f.delete()) f.renameTo(new java.io.File(f.getAbsolutePath() + ".old"));
        } catch (Throwable ignored) {}
    }

    private static void clearTree(java.io.File f) {
        try {
            java.io.File[] kids = f.listFiles();
            if (kids != null) for (java.io.File k : kids) clearTree(k);
            f.delete();
        } catch (Throwable ignored) { }
    }

    /** 遮罩期间被电源键锁屏了没：锁了就先别抢唤醒，等用户解锁时自动解除遮罩 */
    private boolean blackoutLocked = false;

    /** 锁屏兜底：滑动解锁失灵时，按电源键锁屏再解锁，也能把遮罩摘掉 */
    private final android.content.BroadcastReceiver screenReceiver =
            new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
            String a = i == null ? "" : i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                if (blackoutOn) {
                    blackoutLocked = true;
                    log("熄屏挂机：检测到屏幕被锁上（按了电源键）→ 不再抢唤醒，"
                            + "解锁后自动解除遮罩");
                }
            } else if (Intent.ACTION_USER_PRESENT.equals(a)) {
                if (blackoutOn && blackoutLocked) {
                    blackoutLocked = false;
                    log("熄屏挂机：已解锁 → 自动解除遮罩（滑动解锁失灵时的兜底出口）");
                    exitBlackout();
                }
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        INSTANCE = this;
        try {
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_USER_PRESENT);
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, f, android.content.Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenReceiver, f);
            }
        } catch (Throwable t) {
            log("锁屏兜底：监听锁屏状态失败 " + t);
        }
        if (core == null) core = new VdCore(this, this::log);   /* 复用界面先建好的那个 */
        new Thread(this::healTimeout, "heal-timeout").start();
        synchronized (PENDING) {
            for (String p : PENDING) log(p);
            PENDING.clear();
        }

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CH, "虚拟屏", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        NOTIF_SVC = this;
        Notification n = new Notification.Builder(this, CH)
                .setContentTitle("虚拟屏运行中")
                .setContentText("刀剑乱舞在虚拟屏里跑，点开可关闭")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setOngoing(true).build();
        startForeground(1, n);
        buildNotify();

        /* 锁屏后别让 CPU 睡：不然虚拟屏不渲染、帧就停了 */
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "touken:vd");
            wl.setReferenceCounted(false);
            wl.acquire(12L * 60 * 60 * 1000);
            lockAt = System.currentTimeMillis();
            log("已持有常驻唤醒锁（12 小时，到期自动续），锁屏后 CPU 不会睡");
        } catch (Throwable t) {
            log("唤醒锁失败：" + t);
        }

        /* 启动只删旧版那份重复的外置日志；本版这份要留着 —— 上次为什么停、错在哪都在里面，
           越攒越大由 4MB 上限自己截尾，不用每次开 App 就清干净 */
        dropLegacyLog();
        loadLogTail();

        cleanupOldDownloads();
        log("===== 本次运行开始 =====");
        /* 屏幕常亮：只有任务在跑（或熄屏挂机）时才接管；没跑任务就只做一件事 ——
           把旧版本留下的「永不熄屏」修回正常值，别让用户待机时等不到自动锁屏。 */
        /* 这两件事都要走 shell（要 1～2 秒），放到后台线程，别卡着首页第一帧 */
        new Thread(() -> {
            try {
                if (Pilot.running) {
                    screenOn();
                } else {
                    log("服务启动：没有任务在跑 → 不占屏幕常亮、不改自动锁屏时间");
                    repairStuckTimeout();
                }
            } catch (Throwable t) {
                log("服务启动的屏幕设置出错：" + t);
            }
        }, "svc-screen").start();
        log("常驻服务已启动，端口 " + PORT);
        startServer();
        startHeartbeat();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        running = false;
        try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
        try { if (core != null) core.sh("settings put global policy_control null"); } catch (Throwable ignored) {}
        screenOff();
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
        if (core != null) core.release();
        core = null;
        super.onDestroy();
    }

    /** 界面「运行日志」顶部那行状态（第几轮 / 在哪个阶段 / 过了几个点），只由 Pilot 更新 */
    public static volatile String STATE = "";

    /* ===== 常驻通知：第一行任务名（大、粗）、第二行进度统计、第三行最新一条运行日志 ===== */
    /** 第二行那句进度统计（第几轮 / 在干嘛 / 过了几个战斗点），由 Pilot 和卡片事件更新 */
    public static volatile String NOTIF_SUB = "";
    /** 标题右边的任务进度「第几个/共几个」：只算勾得且有执行器的任务，开始唤醒不计 */
    public static volatile int TASK_TOTAL = 0;
    public static volatile int TASK_NOW = 0;
    private static volatile VdService NOTIF_SVC;
    private android.os.Handler nHandler;
    private Runnable nTask;
    private long nAt = 0;

    /** 让通知栏刷新（800ms 节流，免得每帧都推一次通知进程） */
    public static void scheduleNotify() {
        VdService v = NOTIF_SVC;
        if (v != null) v.pushNotify();
    }

    private void pushNotify() {
        try {
            if (nHandler == null) nHandler = new android.os.Handler(getMainLooper());
            if (nTask == null) nTask = new Runnable() {
                @Override public void run() { nAt = System.currentTimeMillis(); buildNotify(); }
            };
            long wait = Math.max(0, 800 - (System.currentTimeMillis() - nAt));
            nHandler.removeCallbacks(nTask);
            nHandler.postDelayed(nTask, wait);
        } catch (Throwable ignored) {}
    }

    private void buildNotify() {
        try {
            if (NOTIF_SVC != this) return;
            String title = taskTitleNow();
            /* 第一行只要任务名本身：把标题里「· 图号 · 轮数」这类尾巴都截掉 */
            if (title != null) {
                int cut = title.indexOf(" · ");
                if (cut > 0) title = title.substring(0, cut);
            }
            /* 任务名右边补一个「1/3」这样的任务进度（开始唤醒不计入） */
            if (title != null && TASK_TOTAL > 0 && TASK_NOW > 0) {
                title = title + "　" + TASK_NOW + "/" + TASK_TOTAL;
            }
            String sub = NOTIF_SUB == null ? "" : NOTIF_SUB.trim();
            String live = LAST_BRIEF == null ? "" : LAST_BRIEF.trim();
            if (title == null || title.isEmpty()) {
                title = Pilot.running ? "AutoTR · 运行中" : "AutoTR · 未运行";
            }
            if (sub.isEmpty()) sub = Pilot.running ? "运行中" : "未运行";
            if (live.isEmpty()) live = "等着新消息…";
            /* 第一行任务名用系统标题（加粗变大），第二、三行走正文两行；
               不放自定义图标，也不放左侧大图，交给系统只留状态栏那颗小图标 */
            String body = sub + "\n" + live;
            android.content.Intent it = new android.content.Intent(this, MainActivity.class);
            it.setFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pflags = android.os.Build.VERSION.SDK_INT >= 23
                    ? android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE
                    : android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 1, it, pflags);
            Notification.Builder b = new Notification.Builder(this, CH)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, b.build());
        } catch (Throwable ignored) {}
    }

    /** 现在正在跑的那个任务名（卡片里第一条还没折叠的） */
    static String taskTitleNow() {
        try {
            synchronized (CARDS) {
                for (TaskCard c : CARDS) if (!c.done) return c.title;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /* ===== 运行日志面板的「任务卡片」：一个任务一张卡，跑完折叠成两行 ===== */
    public static class TaskCard {
        public String key, title;
        public volatile boolean done = false;
        public volatile String status = "运行中";
        /** 卡片顶部那行动态进度（第几轮 / 在干嘛 / 过了几个点），只在跑的时候显示 */
        public volatile String live = "";
        /** 紧凑卡（刷花那种三行卡）：第一行标题·运行中、第二行 live、第三行 brief，不再滚日志 */
        public volatile boolean compact = false;
        /** 紧凑卡第三行：只留最新一条，覆盖写 */
        public volatile String brief = "";
        public final java.util.List<String> lines =
                java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        public volatile long t0 = System.currentTimeMillis();
        public volatile long t1 = 0;
    }

    public static final java.util.List<TaskCard> CARDS =
            java.util.Collections.synchronizedList(new java.util.ArrayList<TaskCard>());
    /** 卡片有变化就 +1，界面据此重画（不做逐行刷新，省得每秒重排） */
    public static volatile int CARDS_VER = 0;
    /** 最新一条「关键日志」的正文（不带时间前缀），熄屏遮罩第二行就显示它 */
    public static volatile String LAST_BRIEF = "";
    /** 卡住中（连续没新帧 / 正在唤回）：状态行改说「等待执行任务」 */
    public static volatile boolean STALLED = false;

    /** 开跑前清空上一场的卡片 */
    public static synchronized void cardsReset() {
        CARDS.clear();
        CARDS_VER++;
        NOTIF_SUB = "";
        scheduleNotify();
    }

    /** 开一张卡（同一个 key 已经存在就复用、重新展开） */
    public static synchronized TaskCard cardOpen(String key, String title) {
        for (TaskCard c : CARDS) {
            if (c.key.equals(key)) {
                c.done = false;
                c.status = "运行中";
                c.lines.clear();
                c.live = "";
                c.t0 = System.currentTimeMillis();
                c.t1 = 0;
                CARDS_VER++;
                return c;
            }
        }
        TaskCard c = new TaskCard();
        c.key = key;
        c.title = title;
        CARDS.add(c);
        CARDS_VER++;
        return c;
    }

    /** 改卡片标题（第一行），例如轮数往前走的时候实时更新 */
    public static synchronized void cardTitle(String key, String title) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            if (title == null || title.equals(c.title)) return;
            c.title = title;
            CARDS_VER++;
            scheduleNotify();
            return;
        }
    }

    /** 有没有这张卡（没开过的任务就不该往它里面写状态） */
    public static synchronized boolean cardExists(String key) {
        for (TaskCard c : CARDS) if (c.key.equals(key)) return true;
        return false;
    }

    /** 第二行那句进度统计（通知栏副标题） */
    public static synchronized void notifySub(String text) {
        String t = text == null ? "" : text.trim();
        if (t.equals(NOTIF_SUB)) return;
        NOTIF_SUB = t;
        scheduleNotify();
    }

    /** 更新卡片顶部那行动态进度（不追加，覆盖） */
    public static synchronized void cardLive(String key, String text) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            if (text == null) text = "";
            if (text.equals(c.live)) return;
            c.live = text;
            CARDS_VER++;
            scheduleNotify();
            return;
        }
    }

    /** 切「紧凑卡」：只显示 标题·运行中 / live / brief 三行，不再滚日志 */
    public static synchronized void cardCompact(String key, boolean on) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            if (c.compact == on) return;
            c.compact = on;
            CARDS_VER++;
            return;
        }
    }

    /** 紧凑卡第三行（动态日志）：覆盖写，不追加 */
    public static synchronized void cardBrief(String key, String text) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            String t = text == null ? "" : text;
            LAST_BRIEF = t;
            if (t.equals(c.brief)) return;
            c.brief = t;
            CARDS_VER++;
            return;
        }
    }

    /** 往卡里加一行（最多留 60 行，避免长跑把内存撑大） */
    public static synchronized void cardLine(String key, String line) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            LAST_BRIEF = line;
            c.lines.add("[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] " + line);
            if (c.lines.size() > 60) c.lines.remove(0);
            CARDS_VER++;
            return;
        }
    }

    /** 把已经折叠的卡重新展开（保留标题和已写下的行，只把「完成」状态收回） */
    public static synchronized void cardReopen(String key, String live) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            c.done = false;
            c.status = null;
            if (live != null) c.live = live;
            CARDS_VER++;
            scheduleNotify();
            return;
        }
    }

    /** 关这张卡：折叠成两行（第一行任务名，第二行完成状态） */
    public static synchronized void cardDone(String key, String status) {
        for (TaskCard c : CARDS) {
            if (!c.key.equals(key)) continue;
            c.done = true;
            c.status = status == null ? "完成" : status;
            c.t1 = System.currentTimeMillis();
            CARDS_VER++;
            NOTIF_SUB = c.status;
            scheduleNotify();
            return;
        }
    }

    public static void setState(String s) {
        if (s != null) STATE = s;
    }

    /**
     * 详细日志：进内存缓冲 + 落盘（用户要发给豆包排查的那份），不进运行日志面板。
     * 面板只放「客户看得懂的循环状态」，所以逐步识别、模板分数、注入耗时都走这里。
     */
    public static void detail(String s) {
        VdService i = INSTANCE;
        if (i == null) { synchronized (PENDING) { PENDING.add(s); } return; }
        i.logTo(s, false);
    }

    /** 关键日志：详细日志照写，同时显示在运行日志面板（用户要看的那几件事） */
    public static void status(String s) {
        VdService i = INSTANCE;
        if (i == null) { synchronized (PENDING) { PENDING.add(s); } return; }
        i.logTo(s, true);
    }

    public void log(String s) { logTo(s, true); }

    /* 后台日志上限：超过 4 MB 就把最老的截掉只留最近 2 MB，绝不让它无限长。
       以前是按行往 Android/data/.../files/运行日志.txt 一直追加、从不回收，
       挂久了就几百 MB 且「清除缓存」清不到（系统把它算应用数据）。 */
    private static final long LOG_CAP = 4L * 1024 * 1024;
    private static final long LOG_KEEP = 2L * 1024 * 1024;
    private static final long LOG_PUB_MS = 5000;   /* 往缓存目录同步一份，最多 5 秒一次 */
    private long logPubAt = 0;

    private void logTo(String s, boolean toPanel) {
        String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "] " + s;
        ALL.append(line).append("\n");
        if (ALL.length() > 8000) ALL.delete(0, 3000);
        if (toPanel) LAST_BRIEF = s;
        Sink sk = toPanel ? SINK : null;
        if (sk != null) try { sk.line(line); } catch (Throwable ignored) {}
        try {
            /* 写在 App 自己的内部目录（不是 Android/data，系统不把它算成可清的缓存） */
            File f = new File(getFilesDir(), "运行日志.txt");
            FileOutputStream fo = new FileOutputStream(f, true);
            fo.write((line + "\n").getBytes("UTF-8"));
            fo.close();
            if (f.length() > LOG_CAP) trimLog(f);
            long now = System.currentTimeMillis();
            if (now - logPubAt >= LOG_PUB_MS) {
                logPubAt = now;
                if (core != null) core.publish(f, VdCore.SUB_LOG, "运行日志.txt");
            }
        } catch (Throwable ignored) {}
    }

    /** 启动时把上一次的日志尾部接回内存：日志页一打开就能看到历史，不是一片空白 */
    private void loadLogTail() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "运行日志.txt");
            if (!f.exists() || f.length() == 0) return;
            long len = f.length();
            long skip = Math.max(0, len - 120_000);        /* 只接最近约 120KB，够了 */
            java.io.RandomAccessFile rf = new java.io.RandomAccessFile(f, "r");
            byte[] buf = new byte[(int) (len - skip)];
            rf.seek(skip);
            rf.readFully(buf);
            rf.close();
            String all = new String(buf, "UTF-8");
            String[] lines = all.split("\n");
            StringBuilder sb = new StringBuilder();
            int from = Math.max(0, lines.length - 40);   /* 只回填最后 40 行，够看就行，别拖慢启动 */
            for (int i = from; i < lines.length; i++) {
                if (i == from && skip > 0) continue;        /* 第一行可能被切断，丢掉 */
                sb.append(lines[i]).append("\n");
            }
            synchronized (ALL) {
                ALL.setLength(0);
                ALL.append(sb);
                if (sb.length() > 0) ALL.append("\n");
            }
            log("接着上一条写（已有日志 " + (len / 1024) + " KB，自己留最近 4MB）");
        } catch (Throwable ignored) {}
    }

    /** 日志超上限：只留文件尾部最近 LOG_KEEP 那段，原文件写回 */
    private void trimLog(File f) {
        try {
            long len = f.length();
            long skip = Math.max(0, len - LOG_KEEP);
            java.io.RandomAccessFile rf = new java.io.RandomAccessFile(f, "rw");
            byte[] buf = new byte[(int) (len - skip)];
            rf.seek(skip);
            rf.readFully(buf);
            rf.setLength(0);
            rf.seek(0);
            rf.write(buf);
            rf.close();
            /* 从中间截出来的第一行可能是半行，丢掉它免得日志一开头是乱码 */
            int nl = 0;
            while (nl < buf.length && buf[nl] != '\n') nl++;
            if (nl > 0 && nl < buf.length - 1) {
                java.io.RandomAccessFile rf2 = new java.io.RandomAccessFile(f, "rw");
                byte[] rest = new byte[buf.length - nl - 1];
                System.arraycopy(buf, nl + 1, rest, 0, rest.length);
                rf2.setLength(0);
                rf2.write(rest);
                rf2.close();
            }
        } catch (Throwable ignored) {}
    }

    /** 旧版把整份日志写在 App 外部私有目录里，越写越大、清缓存也清不到 —— 启动时删掉 */
    private void dropLegacyLog() {
        try {
            File f = new File(getExternalFilesDir(null), "运行日志.txt");
            if (f.exists() && f.delete()) log("已删除旧版日志副本（原来堆在应用数据目录，清缓存清不到）");
        } catch (Throwable ignored) {}
    }

    /** 清掉之前版本丢在 Download 里的日志（MediaStore 删除 + shell rm 双保险） */
    private void cleanupOldDownloads() {
        int n = 0;
        try {
            android.content.ContentResolver cr = getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            n = cr.delete(col, android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[]{"运行日志.txt","虚拟屏测试日志.txt"});
        } catch (Throwable ignored) {}
        try {
            if (core != null) {
                core.sh("rm -f \"/storage/emulated/0/Download/运行日志.txt\" \"/storage/emulated/0/Download/虚拟屏测试日志.txt\"");
            }
        } catch (Throwable ignored) {}
        log("已清理 Download 里的旧日志（" + (n > 0 ? "删掉 " + n + " 条" : "没有或已被 shell 清掉") + "）");
    }

    /** 接管屏幕常亮：超时设成无限 + 持 SCREEN_BRIGHT 锁；只有服务结束时才恢复 */
    private void screenOn() {
        try {
            if (core != null) {
                /* 先记下用户本来的自动锁屏时间，退出时按原值还原，不把「永不锁屏」留给用户。
                   注意两个坑（v0.252 日志实锤）：
                   1) oneLine 会带「[0] 」前缀，直接拼进 settings put 是非法参数，写不进去；
                   2) 旧版本可能已经把系统值改成 2147483647（永不熄屏），这时读到的「原值」是假的，
                      再还原回去等于永远不熄屏 —— 所以超过 1 天的值一律不认。 */
                /* 不再动系统「自动锁屏时间」这条全局设置。
                   以前为了防锁屏把它写成 2147483647（永不），一旦进程被系统回收/被杀，
                   这个值就永远留在系统里 —— 手机待机时再也不会自己熄屏（用户说的「又变常亮」）。
                   现在常亮只靠下面那把屏幕唤醒锁：锁跟着进程走，进程一没，锁自动释放，不留后遗症。 */
                if (origTimeout == null) origTimeout = resolveOrigTimeout();
            }
            if (screenWl == null) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                screenWl = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                        | android.os.PowerManager.ON_AFTER_RELEASE, "touken:screen");
                screenWl.setReferenceCounted(false);
            }
            if (!screenWl.isHeld()) screenWl.acquire(12L * 60 * 60 * 1000);
            log("屏幕常亮已接管：超时=永不 + SCREEN_BRIGHT 锁（防止 60 秒自动锁屏把游戏按停）");

            /* 不再改系统方向设置：那是全局设置，会把手机上所有 App 一起锁成横屏。
               虚拟屏的方向在创建时就固定为 rotation=0，跟物理机转不转没关系，不需要这层保险。 */
            log("不改系统方向设置（虚拟屏方向独立，不会影响其他 App）");
        } catch (Throwable t) {
            log("屏幕常亮失败：" + t);
        }
    }

    /**
     * 旧版本留下的坑：以前把系统「自动锁屏时间」写成「永不」，进程一死这个值就没人还原了，
     * 手机待机永远不熄屏。服务一启动就顺手查一次，超过 1 天的一律视为脏值，改回 30 分钟。
     * 不动用户自己设的合理值（1 天以内一律当用户的选择）。
     */
    private void healTimeout() {
        try {
            if (core == null) return;
            String cur = VdCore.oneLine(core.sh("settings get system screen_off_timeout"));
            Long v = null;
            try { v = Long.parseLong(cur); } catch (Throwable ignored) {}
            if (v == null || v < TO_MAX_SANE) return;
            core.sh("settings put system screen_off_timeout 1800000");
            log("⚠ 系统自动锁屏时间被旧版本写成了「永不」（" + v + "ms），已恢复为 30 分钟 —— "
                    + "手机现在可以正常待机熄屏");
        } catch (Throwable t) {
            log("检查自动锁屏时间失败：" + t);
        }
    }

    private void screenOff() {
        /* 老版本（<=v0.026）可能把系统方向锁成过横屏：这里顺手还原一次，避免后遗症 */
        if (core != null) {
            try {
                core.sh("settings put system accelerometer_rotation 1");
                log("已确认系统自动旋转为开启状态（修掉老版本锁横屏的后遗症）");
            } catch (Throwable ignored) {}
        }
        try { if (screenWl != null && screenWl.isHeld()) screenWl.release(); } catch (Throwable ignored) {}
        restoreTimeout();
        log("屏幕常亮已交还系统");
    }

    private static final String PREF = "vd_pref";
    private static final String KEY_ORIG_TO = "orig_screen_timeout";
    /** 自动锁屏时间超过 1 天，就一定不是用户自己设的（是我们以前写的「永不」），不能当原值 */
    private static final long TO_MAX_SANE = 86400000L;

    /** 把 oneLine 输出（可能带「[0] 」前缀/报错文本/null）洗成一个可信的自动锁屏毫秒数，不可信返回 null */
    private static String saneTimeout(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        int rb = s.indexOf(']');           /* 去掉 "oneLine" 的 "[0] " 前缀 */
        if (s.charAt(0) == '[' && rb > 0) s = s.substring(rb + 1).trim();
        if (!s.matches("\\d+")) return null;   /* null / Exception / 报错文本一律不要 */
        long v;
        try { v = Long.parseLong(s); } catch (Throwable t) { return null; }
        if (v <= 0 || v > TO_MAX_SANE) return null;
        return String.valueOf(v);
    }

    /** 原自动锁屏时间：读系统值 → 不可信就看上次存下的 → 都没有就用 60 秒 */
    private String resolveOrigTimeout() {
        String sys = null;
        try { sys = saneTimeout(VdCore.oneLine(core.sh("settings get system screen_off_timeout"))); } catch (Throwable ignored) {}
        String saved = null;
        try {
            saved = getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_ORIG_TO, null);
            saved = saneTimeout(saved);
        } catch (Throwable ignored) {}
        String use;
        if (sys != null) { use = sys; }
        else if (saved != null) {
            use = saved;
            log("系统里的自动锁屏时间是「永不/异常」（" + VdCore.oneLine(core.sh(
                    "settings get system screen_off_timeout")) + "），按上次记下的 " + use + "ms 还原");
        } else {
            use = "60000";
            log("系统里的自动锁屏时间是「永不/异常」，也没有历史记录 → 按默认 60 秒还原");
        }
        try { getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(KEY_ORIG_TO, use).apply(); } catch (Throwable ignored) {}
        log("记下原自动锁屏时间：" + use + "ms（后台运行/关服务/停止任务时按它还原）");
        return use;
    }

    /** 没跑任务时：系统里如果还是旧版本留下的「永不熄屏」，修回正常值 */
    private void repairStuckTimeout() {
        if (core == null) return;
        String raw = null;
        try { raw = VdCore.oneLine(core.sh("settings get system screen_off_timeout")); } catch (Throwable ignored) {}
        if (saneTimeout(raw) != null) {
            log("系统自动锁屏时间正常（" + raw + "），不动它");
            return;
        }
        log("发现系统自动锁屏时间是「永不/异常」（" + raw + "）——旧版本留下的，现在修回正常值");
        restoreTimeout();
    }

    /** 真正把自动锁屏时间写回系统，并回读校验，写失败/写不进去都要在日志里说清楚 */
    private void restoreTimeout() {
        if (core == null) return;
        if (origTimeout == null) origTimeout = resolveOrigTimeout();
        try {
            core.sh("settings put system screen_off_timeout " + origTimeout);
        } catch (Throwable t) {
            log("还原自动锁屏时间失败：" + t);
            return;
        }
        String now = null;
        try { now = saneTimeout(VdCore.oneLine(core.sh("settings get system screen_off_timeout"))); } catch (Throwable ignored) {}
        String raw = null;
        try { raw = VdCore.oneLine(core.sh("settings get system screen_off_timeout")); } catch (Throwable ignored) {}
        if (origTimeout.equals(now)) {
            log("自动锁屏时间已还原为 " + now + "ms，手机可正常待机熄屏");
        } else {
            log("⚠ 自动锁屏时间还原没生效：想写 " + origTimeout + "ms，系统现在还是 "
                    + (raw == null ? "读不到" : raw));
        }
    }

    /**
     * 后台运行（App 退到后台、但任务还在跑）时把屏幕还给系统：
     * 只保留 CPU 唤醒锁让虚拟屏继续渲染，不再占着 SCREEN_BRIGHT、也不再改全局自动锁屏时间。
     * 这样用户切去用别的 App / 回桌面时，手机能正常自动锁屏、也不会被我们拖着一直亮。
     */
    private void yieldScreen() {
        try { if (screenWl != null && screenWl.isHeld()) screenWl.release(); } catch (Throwable ignored) {}
        restoreTimeout();
        log("后台运行：已交还屏幕常亮（真机能正常自动锁屏），只保留 CPU 唤醒锁跑虚拟屏");
    }

    /** 界面是否在前台：决定「要不要占着真机屏幕」和「看门狗能不能自动唤醒」 */
    public static volatile boolean APP_FG = true;
    private static String origTimeout = null;

    public static void setAppFg(boolean fg) {
        if (APP_FG == fg) return;
        APP_FG = fg;
        VdService i = INSTANCE;
        if (i == null) return;
        if (fg) {
            i.log("界面回到前台：重新接管屏幕常亮");
            if (Pilot.running || i.blackoutOn) i.screenOn();
        } else {
            if (i.blackoutOn) {
                i.log("切到后台（熄屏挂机页仍盖在最上层，屏幕保持常亮）");
                return;
            }
            i.yieldScreen();
        }
    }

    /** 开始任务：重新接管屏幕常亮（停止任务时交还过，重启任务要再拿回来） */
    public static void onTaskStarted() {
        VdService i = INSTANCE;
        if (i == null) return;
        new Thread(() -> {
            try { i.screenOn(); } catch (Throwable t) { i.log("任务启动接管屏幕失败：" + t); }
        }, "screen-on-task").start();
    }

    /**
     * 停止任务：把屏幕交还给系统。
     * 以前只有「关掉全部服务」才还原自动锁屏时间，点了「停止任务」之后手机就一直不熄屏，
     * 用户待机时等不到系统自动锁屏 —— 现在停止任务的瞬间就还原。
     */
    public static void onTaskStopped() {
        VdService i = INSTANCE;
        if (i == null) return;
        new Thread(() -> {
            try {
                /* 停止任务就是要停手：熄屏挂机遮罩也一起摘掉，否则它会一直把屏幕点亮着 */
                if (i.blackoutOn) {
                    i.log("任务已停止：顺手把熄屏挂机遮罩也摘掉（不然屏幕会一直常亮）");
                    i.exitBlackout();
                }
                i.yieldScreen();
                i.log("任务已停止：屏幕已交还系统");
            } catch (Throwable t) { i.log("停止任务后交还屏幕失败：" + t); }
        }, "screen-off-task").start();
    }

    private android.view.View blackView;
    private boolean blackoutOn = false;          /* 遮罩是否在使用（含等待 Activity 起来的那一瞬） */
    private BlackoutActivity blackPage = null;   /* 全屏遮罩页 */
    private android.os.PowerManager.WakeLock screenWl;
    private String prevAccel = null;

    /**
     * 熄屏挂机遮罩：黑底 + 大时钟 + 电量 + 状态行 + 底部「向右滑动解锁」。
     * 纯自绘，不依赖系统锁屏；布局全部按屏宽等比换算，横竖屏都不变形。
     */
    public class BlackoutView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downX = -1f, dragX = 0f;
        private long lastTap = 0;
        private final long born = System.currentTimeMillis();
        private final Runnable tick = () -> invalidate();
        /* 解锁条的位置（onDraw 里算出来，触摸只认这块区域） */
        private float barL, barT, barW, barH;

        BlackoutView(android.content.Context c) { super(c); }

        void stopTick() { removeCallbacks(tick); }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            postDelayed(tick, 1000);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        private int battery() {
            try {
                android.os.BatteryManager bm = (android.os.BatteryManager) getSystemService(BATTERY_SERVICE);
                return bm == null ? -1 : bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            } catch (Throwable t) { return -1; }
        }

        /** 现在正在跑的那个任务名（卡片里第一条还没折叠的） */
        private String runningTaskTitle() {
            try {
                synchronized (CARDS) {
                    for (TaskCard c : CARDS) if (!c.done) return c.title;
                }
            } catch (Throwable ignored) {}
            return null;
        }

        /** 一行文字按宽度截断，超了加省略号 */
        private String fit(String t, float maxW) {
            if (t == null) return "";
            if (p.measureText(t) <= maxW) return t;
            while (t.length() > 4 && p.measureText(t + "…") > maxW) t = t.substring(0, t.length() - 1);
            return t + "…";
        }

        /** 取日志末尾几行，去掉 [HH:mm:ss] 前缀，超宽截断 */
        private java.util.List<String> recentLog(int n, float maxW) {
            java.util.List<String> out = new java.util.ArrayList<>();
            try {
                String all = ALL.toString().replace("\r", "");
                String[] lines = all.split("\n");
                int from = Math.max(0, lines.length - n);
                for (int i = from; i < lines.length; i++) {
                    String t = lines[i];
                    if (t.startsWith("[")) {
                        int rb = t.indexOf(']');
                        if (rb > 0) t = t.substring(rb + 1).trim();
                    }
                    if (t.isEmpty()) continue;
                    if (p.measureText(t) > maxW) {
                        while (t.length() > 4 && p.measureText(t + "…") > maxW) {
                            t = t.substring(0, t.length() - 1);
                        }
                        t = t + "…";
                    }
                    out.add(t);
                }
            } catch (Throwable ignored) {}
            return out;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(0xFF000000);

            /* ① 时钟（顶部） */
            String hhmm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(0xFF8E8E8E);
            p.setTextSize(w * 0.135f);
            c.drawText(hhmm, w / 2f, h * 0.165f, p);

            /* ② 第一行：现在哪个任务在跑（只显示任务名，不堆细节） */
            int lvl = battery();
            String cur = runningTaskTitle();
            String l1 = cur == null ? "当前没有任务在跑" : "正在跑：" + cur;
            p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(w * 0.040f);
            p.setColor(0xFF9A9A9A);
            c.drawText(fit(l1, w * 0.86f), w / 2f, h * 0.220f, p);

            /* ③ 第二行：实时最新一条运行日志（只这一行，超宽自动省略） */
            String l2 = LAST_BRIEF == null || LAST_BRIEF.trim().isEmpty()
                    ? "等着新消息…" : LAST_BRIEF.trim();
            if (lvl >= 0) l2 = l2 + "　·　电量 " + lvl + "%";
            p.setTextSize(w * 0.032f);
            p.setColor(0xFF6E6E6E);
            c.drawText(fit(l2, w * 0.88f), w / 2f, h * 0.275f, p);

            /* ④ 底部滑动解锁条 */
            float barH = w * 0.125f, barW = w * 0.80f;
            float barL = (w - barW) / 2f, barT = h - barH - w * 0.085f;
            this.barL = barL; this.barT = barT; this.barW = barW; this.barH = barH;
            float barR2 = barH / 2f;
            android.graphics.RectF barRect =
                    new android.graphics.RectF(barL, barT, barL + barW, barT + barH);
            p.setStyle(Paint.Style.FILL);
            /* 轨道：上浅下深的竖向渐变，做出一点凹槽感，不再是一块死板的纯色 */
            p.setShader(new android.graphics.LinearGradient(0, barT, 0, barT + barH,
                    0xFF2A2A2A, 0xFF121212, android.graphics.Shader.TileMode.CLAMP));
            c.drawRoundRect(barRect, barR2, barR2, p);
            p.setShader(null);

            float knob = barH * 0.86f;
            float knobX = barL + (barH - knob) / 2f + dragX;
            float knobCx = knobX + knob / 2f;
            /* 填充右端停在圆钮圆心，用整条轨道高度的半圆收口，把圆钮包在里面 */
            float fillRight = Math.min(barL + barW, knobCx);
            float fillA = Math.min(1f, dragX / (barH * 0.5f));

            if (dragX > 0.5f) {
                android.graphics.Path barPath = new android.graphics.Path();
                barPath.addRoundRect(barRect, barR2, barR2, android.graphics.Path.Direction.CW);
                int save1 = c.save();
                c.clipPath(barPath);
                /* 填充：左浅右浓的横向渐变 + 随拖动淡入，避免一下子糊上一块深色 */
                int a0 = (int) (0xB0 * fillA) << 24, a1 = (int) (0xF0 * fillA) << 24;
                p.setShader(new android.graphics.LinearGradient(barL, 0, Math.max(barL + 1f, fillRight), 0,
                        a0 | 0xFFE7B3C1, a1 | 0xFFC9788E, android.graphics.Shader.TileMode.CLAMP));
                android.graphics.RectF fr = new android.graphics.RectF(barL, barT, fillRight, barT + barH);
                c.drawRoundRect(fr, barR2, barR2, p);
                p.setShader(null);
                c.restoreToCount(save1);
            }

            /* 文字只画在填充区右侧：滑到哪里，哪里的字就消失 */
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(w * 0.038f);
            p.setLetterSpacing(0.18f);
            p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            p.setColor(0xFFAEAEAE);
            int save2 = c.save();
            c.clipRect(fillRight, barT, barL + barW, barT + barH);
            /* 水平按整条胶囊的中心对齐，垂直用字体度量做光学居中 */
            Paint.FontMetrics fm = p.getFontMetrics();
            float textCy = barT + barH / 2f - (fm.ascent + fm.descent) / 2f;
            c.drawText("向右滑动解锁", barL + barW / 2f, textCy, p);
            p.setLetterSpacing(0f);
            c.restoreToCount(save2);

            /* 圆钮：先垫一层淡淡的投影，再画球面渐变的实体，看起来是凸起的 */
            p.setColor(0x33000000);
            c.drawCircle(knobCx, barT + barH / 2f + barH * 0.045f, knob / 2f, p);
            p.setShader(new android.graphics.RadialGradient(
                    knobCx - knob * 0.18f, barT + barH / 2f - knob * 0.22f, knob * 0.85f,
                    dragX > 0f ? 0xFFFFFFFF : 0xFFD8D8D8,
                    dragX > 0f ? 0xFFE6D3D9 : 0xFF9A9A9A,
                    android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(knobCx, barT + barH / 2f, knob / 2f, p);
            p.setShader(null);

            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(0xFF8A5566);
            p.setTextSize(knob * 0.52f);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            c.drawText("\u203A", knobCx, barT + barH / 2f + knob * 0.19f, p);

            postDelayed(tick, 1000);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            int w = getWidth(), h = getHeight();
            float x = e.getX(), y = e.getY();
            /* 只有解锁条区域可以操作，其余位置一律吃掉，点哪都没反应 */
            boolean onBar = barW > 0 && x >= barL - w * 0.02f && x <= barL + barW + w * 0.02f
                    && y >= barT - barH * 0.5f && y <= barT + barH * 1.5f;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (!onBar) {
                        downX = -1f;
                        dragX = 0f;
                        /* 不滑解锁条就进不去，但点空白处可以「亮一下」看看时钟和日志 */
                        try {
                            if (getContext() instanceof BlackoutActivity) {
                                ((BlackoutActivity) getContext()).peekInfo();
                            }
                        } catch (Throwable ignored) {}
                        return true;
                    }
                    downX = x;
                    dragX = 0f;
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (downX < 0) return true;
                    /* 拖着走：最多只能拖到条的最右端，滑到底才算数 */
                    dragX = Math.max(0f, Math.min(Math.max(1f, barW - barH), x - downX));
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    /* 必须一路滑到右端才解锁，中途松手一律回弹 */
                    boolean slid = downX >= 0
                            && dragX >= Math.max(1f, barW - barH) - w * 0.015f;
                    downX = -1f;
                    dragX = 0f;
                    if (slid) {
                        try {
                            if (getContext() instanceof BlackoutActivity) {
                                ((BlackoutActivity) getContext()).releaseBrightness();
                            }
                        } catch (Throwable ignored) {}
                        log("熄屏挂机：滑动解锁");
                        exitBlackout();
                    }
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    downX = -1f;
                    dragX = 0f;
                    invalidate();
                    return true;
            }
            return true;
        }
    }

    /** 熄屏挂机：屏幕保持点亮（防 DOZE 停渲染）+ 全黑遮罩 + 亮度 1% */
    private final android.os.Handler blackHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    /** 遮罩期间的看门狗：
     *  ① 平时盯着常亮锁、顺手把息屏时间拉到无限；
     *  ② 一旦发现屏幕被关掉（用户按了电源键锁屏），不再抢着点亮，
     *     而是每秒检查一次锁屏状态，等用户解锁后自动解除遮罩（滑动解锁失灵时的兜底）。 */
    private final Runnable blackKeepAwake = new Runnable() {
        @Override
        public void run() {
            if (!blackoutOn) return;
            long next = 3000;
            try {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                android.app.KeyguardManager km =
                        (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                boolean interactive = pm != null && pm.isInteractive();
                boolean locked = km != null && km.isKeyguardLocked();

                if (!interactive) {
                    /* 屏灭了：判定为「用户主动锁屏」，停止抢唤醒，开始等解锁 */
                    if (!blackoutLocked) {
                        blackoutLocked = true;
                        log("熄屏挂机：屏幕已关闭（判定为按电源键锁屏）→ 不再抢唤醒，"
                                + "解锁后会自动解除遮罩");
                    }
                    next = 800;                     /* 解锁后要尽快响应 */
                } else if (blackoutLocked) {
                    if (locked) {
                        log("熄屏挂机：屏幕已亮但仍在锁屏界面 → 等你滑开锁屏");
                        next = 700;
                    } else {
                        blackoutLocked = false;
                        log("熄屏挂机：已解锁 → 自动解除遮罩（兜底出口生效）");
                        exitBlackout();
                        return;
                    }
                } else {
                    if (locked) {
                        log("熄屏挂机：检测到系统锁屏 → 标记为已锁，等解锁后自动解除");
                        blackoutLocked = true;
                        next = 800;
                    } else if (screenWl == null || !screenWl.isHeld()) {
                        log("熄屏挂机：常亮锁丢了 → 重新拿回来");
                        screenOn();
                    }
                    /* 遮罩页自己有 FLAG_KEEP_SCREEN_ON，屏幕本来就不会自动关，不再动全局设置 */
                }
            } catch (Throwable t) {
                log("遮罩看门狗异常：" + t);
            }
            blackHandler.postDelayed(this, next);
        }
    };

    public String enterBlackout() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> log("熄屏挂机：" + enterBlackout()));
            return "已转主线程执行";
        }
        try {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "先给我「显示在其他应用上层」权限，再点一次";
            }
            if (blackoutOn) { exitBlackout(); return "已退出熄屏挂机"; }

            screenOn();
            blackoutOn = true;
            /* 用全屏 Activity 盖住整块屏幕：状态栏、导航栏、手势条都会真正消失，
               这才是「整个屏幕全黑」，悬浮窗做不到（系统栏永远压在它上面）。 */
            try {
                Intent bi = new Intent(this, BlackoutActivity.class);
                bi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(bi);
            } catch (Throwable t) {
                log("熄屏挂机：启动全屏遮罩页失败 → " + t);
            }
            blackHandler.removeCallbacks(blackKeepAwake);
            /* 还原状态栏/导航栏 */
            try { core.sh("settings put global policy_control null"); } catch (Throwable ignored) {}
            blackHandler.postDelayed(blackKeepAwake, 1200);
            /* 状态栏/导航栏是系统窗口，盖在应用上层窗口之上：用沉浸模式把它们收掉，屏幕才是整块黑 */
            try { core.sh("settings put global policy_control immersive.full=*"); } catch (Throwable ignored) {}
            log("熄屏挂机已开启：整屏黑（已收起状态栏/导航栏），只显示时钟、运行日志、解锁条");
            log("  已启动遮罩看门狗：每 20 秒确认屏幕没被系统关掉/锁上，锁丢了自己拿回来");
            return "已开启";
        } catch (Throwable t) {
            log("熄屏挂机失败：" + t);
            return "失败：" + t;
        }
    }

    public void exitBlackout() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(this::exitBlackout);
            return;
        }
        try {
            if (blackoutOn) {
                blackoutOn = false;
                blackoutLocked = false;
                if (blackPage != null) {
                    BlackoutActivity a = blackPage;
                    blackPage = null;
                    try { a.finishAndRemoveTask(); } catch (Throwable t) { try { a.finish(); } catch (Throwable ignored) {} }
                }
            }
            blackHandler.removeCallbacks(blackKeepAwake);
            /* 遮罩一摘，常亮就没有理由继续占着了：App 在后台就立刻交还系统，
               让手机能正常待机熄屏（以前这里一直留着，退出熄屏挂机后手机永远不熄屏）。 */
            if (!APP_FG) {
                yieldScreen();
                log("已退出熄屏挂机，遮罩已摘；App 在后台 → 屏幕常亮已交还系统（手机可正常待机熄屏）");
            } else {
                log("已退出熄屏挂机，遮罩已摘；界面还在前台，屏幕保持常亮");
            }
        } catch (Throwable ignored) {}
    }

    /** 遮罩页开/关时由 Activity 回调，服务据此判断状态与看门狗 */
    void blackoutPageOpened(BlackoutActivity a) {
        blackPage = a;
        blackoutOn = true;
    }

    void blackoutPageClosed(BlackoutActivity a) {
        if (blackPage == a) blackPage = null;
    }

    public static void exitBlackoutS(android.content.Context c) {
        final VdService i = INSTANCE;
        if (i == null) { return; }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(i::exitBlackout);
    }

    public static void enterBlackoutS(android.content.Context c) {
        final VdService i = INSTANCE;
        if (i == null) { logS("服务没起来，先等一会儿"); return; }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            String r = i.enterBlackout();
            i.log("熄屏挂机：" + r);
        });
    }

    public static VdService me() { return INSTANCE; }

    /** 循环不限时以后，唤醒锁必须续：12 小时的锁不续，跑到第 13 小时 CPU 就会睡、帧就停 */
    private void renewLock() {
        try {
            if (wl == null) return;
            if (wl.isHeld()) wl.release();
            wl.acquire(12L * 60 * 60 * 1000);
            lockAt = System.currentTimeMillis();
            log("唤醒锁到期前已续上（再 12 小时）");
        } catch (Throwable t) {
            log("续唤醒锁失败：" + t);
        }
    }

    /** 每 10 秒打一行心跳：后台/锁屏期间帧还在不在更新，一眼能看出来 */
    private void startHeartbeat() {
        Thread t = new Thread(() -> {
            int prev = -1, stall = 0;
            boolean bgSkipLogged = false;
            long lastDiag = 0, lastRevive = 0, lastFocusLog = 0, lastLightWake = 0, lastFocusCheck = 0;
            long lastFrameStat = 0;
            int noFocus = 0;
            while (running) {
                try { Thread.sleep(5000); } catch (Throwable ignored) {}
                if (core == null) continue;
                /* 待机（没跑任务）也要做一次轻自检：宿主进程没了、或这块屏上没游戏窗口、或
                   连续没新帧 → 自己把屏和游戏救回来。以前这里直接 continue，待机黑屏就只能等用户手动点。 */
                if (!Pilot.running) {
                    if (!core.hostAlive()) {
                        log("待机自检：宿主进程不在了（会表现为游戏区一片黑）→ 整块重建");
                        log("  " + core.rebuildNow("待机发现宿主失效"));
                        prev = -1; stall = 0;
                        continue;
                    }
                    int n2 = core.frameCount();
                    int d2 = (prev < 0) ? -1 : (n2 - prev);
                    prev = n2;
                    if (d2 == 0) stall++; else stall = 0;
                    if (stall >= 3) {
                        log("待机自检：约 " + (stall * 5) + " 秒没新帧（游戏区黑着）→ 唤屏 + 把游戏拉回来");
                        log("  " + core.revive());
                        stall = 0;
                    }
                    continue;
                }
                /* 跑到第 10 小时就把 12 小时的唤醒锁续上，保证长时间挂机不缺锁 */
                if (lockAt > 0 && System.currentTimeMillis() - lockAt > 10L * 3600_000L) renewLock();
                int now = core.frameCount();
                int delta = prev < 0 ? -1 : now - prev;
                prev = now;

                String state = "屏=" + core.getDisplayId() + " 帧计数=" + now;
                if (delta < 0) state += "（起始）";
                else if (delta == 0) { state += "（5 秒无新帧！）"; stall++; }
                else { state += "（+" + delta + "）"; stall = 0; STALLED = false; }
                log("心跳 " + state);
                /* 每 30 秒补一行取帧统计：真实帧率、转图耗时、帧间隔峰值（判断有没有被拖慢） */
                if (System.currentTimeMillis() - lastFrameStat > 30000) {
                    lastFrameStat = System.currentTimeMillis();
                    log("   " + core.frameStats());
                }

                /* 宿主进程没了（被系统回收、自己崩了、或停止时被 pkill 后没重建）：
                   注入和帧流一起消失，画面会停住/黑屏，点什么都不会有反应。
                   以前这种情况只能等你点停止再开，现在心跳自己整块重建，后台也照救。 */
                if (!core.hostAlive()) {
                    log("心跳：宿主进程已不在（注入与帧流都断了，画面会停住甚至黑屏）→ 整块重建");
                    log("  " + core.rebuildNow("心跳发现宿主失效"));
                    prev = -1; stall = 0; STALLED = false; noFocus = 0;
                    continue;
                }

                /* 轻唤醒：只唤醒虚拟屏，不等 30 秒的大补救。虚拟屏如果真有了自己的电源组，
                   主屏熄屏/锁屏时它会单独睡过去，帧就断在这里；这条保证它每次都能自己起来。 */
                if (stall >= 2 && System.currentTimeMillis() - lastLightWake > 15000
                        && MainActivity.isWakeOn(this)) {
                    lastLightWake = System.currentTimeMillis();
                    log("轻唤醒：约 " + (stall * 5) + " 秒没新帧，先只唤醒虚拟屏 → " + core.wakeDisplay());
                }

                /* 每 15 秒查一次：游戏窗口还在不在我们这块屏上、还拿没拿到焦点。
                   不在就两次之后拉回来（MaaMeow 里同样有一条「漂移拉回」看门狗）。 */
                if (System.currentTimeMillis() - lastFocusCheck > 15000) {
                    lastFocusCheck = System.currentTimeMillis();
                    int fs = core.gameFocusOnDisplay();
                    if (fs == 0) {
                        noFocus++;
                        log("窗口自检：虚拟屏上没有焦点窗口（游戏被拖回主屏，或被键盘/弹窗顶掉），第 " + noFocus + " 次");
                        if (noFocus >= 2) {
                            noFocus = 0;
                            log("  拉回游戏 → " + VdCore.oneLine(core.revive()));
                        }
                    } else if (fs == 1) {
                        if (noFocus > 0) log("窗口自检：焦点又回到虚拟屏了");
                        noFocus = 0;
                    }
                }

                /* 看门狗：连续 30 秒没新帧（6 次心跳）就自动唤醒并把游戏拉回虚拟屏。
                   以前这里加过「App 在后台就不动手」的条件，结果是：你切到别的 App 挂机时一旦卡住，
                   没人去救，只有切回本软件才继续 —— 就是「偶尔卡住、切回来才动」的直接原因。
                   现在后台也照救：唤醒键带 -d 只唤虚拟屏，am start 也只在该屏上拉，不会点亮/顶掉你的真机界面。 */
                if (stall >= 6 && System.currentTimeMillis() - lastRevive > 60000
                        && MainActivity.isWakeOn(this)) {
                    bgSkipLogged = false;
                    STALLED = true;
                    cardLine("sortie", "等待执行任务…（暂时没反应，正在把游戏唤回来）");
                    lastRevive = System.currentTimeMillis();
                    log("看门狗：连续 " + stall + " 次无新帧（约 " + (stall * 5) + " 秒），尝试唤醒游戏"
                            + (APP_FG || blackoutOn ? "" : "（App 在后台，只动虚拟屏，不碰你的界面）"));
                    log("  " + core.revive());
                    cardLine("sortie", "已唤回游戏，继续执行");
                }

                /* 常亮对账（每 30 秒）：不在前台、也没开熄屏挂机，就不该占着常亮锁。
                   哪条路径漏了交还（切后台、遮罩被系统杀掉、停止任务异常），这里兜回来。 */
                if (!APP_FG && !blackoutOn && screenWl != null && screenWl.isHeld()) {
                    log("常亮对账：App 在后台且没开熄屏挂机，却还占着常亮锁 → 立刻交还系统");
                    yieldScreen();
                }

                /* 后台运行时每 30 秒记一次「系统焦点在谁身上」：
                   如果用户在主屏点输入框、键盘立刻被弹回去，这里就能看到焦点被虚拟屏上的游戏抢走。 */
                if (!APP_FG && !blackoutOn && System.currentTimeMillis() - lastFocusLog > 30000) {
                    lastFocusLog = System.currentTimeMillis();
                    log("焦点自检（键盘" + (core.imeShown() ? "已弹出" : "没弹") + "）：" + VdCore.oneLine(core.sh(
                            "dumpsys window displays | grep -E 'mDisplayId=|mCurrentFocus=|mFocusedApp=' | head -9")));
                }

                /* 连续停滞时每 60 秒打一次电源状态，判断是 CPU 睡了还是渲染停了 */
                if (stall >= 3 && System.currentTimeMillis() - lastDiag > 60000) {
                    lastDiag = System.currentTimeMillis();
                    log("  电源状态：" + VdCore.oneLine(core.sh(
                            "dumpsys power | grep -iE 'mWakefulness=|mScreenOn|mHoldingDisplay'")));
                    log("  屏幕刷新：" + VdCore.oneLine(core.sh(
                            "dumpsys display | grep -E 'mDisplayId=" + core.getDisplayId() + "|state=' | head -6")));
                }
            }
        }, "heartbeat");
        t.setDaemon(true);
        t.start();
    }

    private void startServer() {
        Thread t = new Thread(() -> {
            try {
                ServerSocket ss = new ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"));
                while (running) {
                    Socket sk = ss.accept();
                    new Thread(() -> handle(sk), "http").start();
                }
            } catch (Throwable e) {
                log("端口开不起来：" + e);
            }
        }, "httpd");
        t.setDaemon(true);
        t.start();
    }

    private void handle(Socket sk) {
        try {
            sk.setSoTimeout(8000);
            InputStream in = sk.getInputStream();
            byte[] buf = new byte[2048];
            int n = in.read(buf);
            String req = n > 0 ? new String(buf, 0, n, "UTF-8") : "";
            String first = req.split("\r\n")[0];
            String path = first.contains(" ") ? first.split(" ")[1] : "/";

            if (path.startsWith("/shot")) {
                byte[] png = shotPng();
                if (png == null) send(sk, 503, "image/png", "没画面".getBytes("UTF-8"));
                else send(sk, 200, "image/png", png);
            } else if (path.startsWith("/tap")) {
                int x = intParam(path, "x"), y = intParam(path, "y");
                String r = core == null ? "没服务" : core.tapAt(x, y);
                send(sk, 200, "text/plain; charset=utf-8", ("OK " + r).getBytes("UTF-8"));
            } else if (path.startsWith("/info")) {
                String info = core == null ? "没服务"
                        : "displayId=" + core.getDisplayId() + " frames=" + core.frameCount()
                        + " size=" + core.curWidth() + "x" + core.curHeight();
                send(sk, 200, "text/plain; charset=utf-8", info.getBytes("UTF-8"));
            } else if (path.startsWith("/log")) {
                send(sk, 200, "text/plain; charset=utf-8", ALL.toString().getBytes("UTF-8"));
            } else {
                send(sk, 404, "text/plain; charset=utf-8", "404".getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        } finally {
            try { sk.close(); } catch (Throwable ignored) {}
        }
    }

    private byte[] shotPng() {
        try {
            Bitmap b = core == null ? null : core.snapshot();
            if (b == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, bo);
            b.recycle();
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static int intParam(String path, String key) {
        try {
            int i = path.indexOf(key + "=");
            if (i < 0) return 0;
            String v = path.substring(i + key.length() + 1);
            int amp = v.indexOf('&');
            if (amp > 0) v = v.substring(0, amp);
            return (int) Float.parseFloat(v);
        } catch (Throwable t) {
            return 0;
        }
    }

    private void send(Socket sk, int code, String type, byte[] body) {
        try {
            OutputStream os = sk.getOutputStream();
            String head = "HTTP/1.1 " + code + " OK\r\nContent-Type: " + type
                    + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
            os.write(head.getBytes("UTF-8"));
            os.write(body);
            os.flush();
        } catch (Throwable ignored) {}
    }
}