package com.touken.vdtest;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.util.Locale;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * AutoTR 控制台。虚拟屏活在 VdService 里，界面退到后台、锁屏都不影响。
 *
 * 三页：首页（状态与权限）/ 任务（挂机 + 日志）/ 设置（存储与清理）
 * 主分页：一键挂机 / 战备物资 / 资料查询 / 日志
 * 左列副分页：唤醒 / 日课 / 刷图 / 活动 / 刷花 / 搓糖
 */
public class MainActivity extends Activity {

    /** 字号锁死：系统把字体调大 / 调粗时，这页里的字一律按原大小排，避免版式被挤坏 */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(FontFix.wrap(base));
    }


    /* 配色：灰粉（主色 Theme.c(0xFFC9788E)） */
    /* 界面配色统一从 Theme 色板取（浅色=现值不变，深色=另一套），只影响外观 */
    /** 任务模块总数：0~5 原有，7=一振刷花，8=习合搓糖，6=实时状态（原「本丸资产」已并进顶部「本丸内務」，不再单列） */
    static final int PAGE_COUNT = 9;
    private static int C_BG, C_CARD, C_MAIN, C_MAIN_D, C_TITLE, C_TEXT, C_SUB, C_LINE;

    /** 首页标题左边的小狐图标：用完整版（眼下点纹、鼻梁灰纹、腮红都在） */
    private static final int LOGO_RES = R.drawable.logo_fox_detail;

    /* 资料页（内嵌网页）用到的字段与地址 */
    private static final String GUIDE_BASE = "https://mzh.moegirl.org.cn/";
    /* 统一走 index.php?title=，页面名带「:」或「/」都不会被当成路径拆开 */
    private static final String GUIDE_VIEW = GUIDE_BASE + "index.php?title=";
    private static final String GUIDE_TOPIC = GUIDE_VIEW + Uri.encode("刀剑乱舞");
    private static final String GUIDE_SEARCH =
            GUIDE_BASE + "index.php?title=Special:" + Uri.encode("搜索") + "&search=";
    private FrameLayout bodyHost;
    private FrameLayout guideOverlay;
    private WebView guideWeb;
    private TextView guideTitleTv;
    private TextView guideMoreTv;
    private TextView guideHotTitleTv;   /* 常用直达第一行「课表」的标题，随月份更新 */
    private TextView guideHotNoteTv;    /* 同一行右侧说明，和标题同一串文字 */
    private ScrollView guideScrollHost;
    private TextView lastGuideTv;
    private String guideCurUrl = "", guideCurTitle = "";
    private boolean guideIsSchedule = false;      /* 当前显示的是课表图，不是网页 */
    private volatile boolean keihyoBusy = false;  /* 正在抓课表，防重复 */
    private static final String GUIDE_SCHEDULE_PAGE = GUIDE_VIEW + Uri.encode("刀剑乱舞/活动");
    private static final Pattern P_IMG_SRC = Pattern.compile("<img[^>]+src=\"([^\"]+)\"");
    private static final Pattern P_SCHED_NAME = Pattern.compile("刀剑乱舞(\\d{4})年(\\d{1,2})月课表");
    private static int C_OK, C_BAD, C_WARN, C_IDLE, C_SOFT, C_TRACK;

    /** 状态栏 / 导航栏跟着主题走，深色下图标转白 */
    private void paintSystemBars() {
        try {
            getWindow().setStatusBarColor(C_BG);
            getWindow().setNavigationBarColor(C_BG);
            android.view.View dv = getWindow().getDecorView();
            int f = dv.getSystemUiVisibility();
            if (Theme.dark) {
                f &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) f &= ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                f |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) f |= android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            dv.setSystemUiVisibility(f);
        } catch (Throwable ignored) {}
    }

    private static void usePalette() {
        C_BG = Theme.bg;      C_CARD = Theme.card;    C_MAIN = Theme.primary;
        C_MAIN_D = Theme.primaryD;  C_TITLE = Theme.title;  C_TEXT = Theme.text;
        C_SUB = Theme.sub;    C_LINE = Theme.line;
        C_OK = Theme.ok;      C_BAD = Theme.bad;      C_WARN = Theme.warn;
        C_IDLE = Theme.idle;  C_SOFT = Theme.soft;    C_TRACK = Theme.track;
    }

    public static final String PREF = "vd_pref";

    /** 界面还活着时的引用：到点提醒要不要改成页面顶部横幅，就看这一颗 */
    public static volatile MainActivity INSTANCE;
    public static final String KEY_AUTO_CLEAN = "auto_clean";
    public static final String KEY_MAP_DUMP = "map_dump";
    /** 「保存调试取证」：debug/ 下的截图与逐屏取证，出问题才需要，平时可以关掉 */
    public static final String KEY_DBG = "dbg_dump";
    public static final String KEY_AUTO_BOOT = "auto_boot";
    public static final String KEY_WAKE = "wake_on";
    /* 快捷选项里的自动设置 */
    public static final String Q_MUTE_LAUNCH = "q_mute_launch";
    public static final String Q_KILL_ON_END = "q_kill_on_end";
    public static final String Q_BLACKOUT_POWER = "q_blackout_power";

    /** 「唤醒」是否勾选：决定开始任务时要不要拉起游戏 */
    public static boolean isWakeOn(android.content.Context c) {
        return c.getSharedPreferences(PREF, android.content.Context.MODE_PRIVATE)
                .getBoolean(KEY_WAKE, true);
    }


    /** 唤醒方式：0=启动游戏（只打开），1=登录本丸（打开并进本丸）。默认 1 */
    public static int wakeModeOf(android.content.Context c) {
        int m = c.getSharedPreferences(PREF, android.content.Context.MODE_PRIVATE)
                .getInt(KEY_WAKE_MODE, 1);
        return (m == 0 || m == 1) ? m : 1;
    }

    public static boolean isWakeLogin(android.content.Context c) {
        return wakeModeOf(c) == 1;
    }

    /** 两种唤醒方式都要先把游戏重新打开，所以只要有总开关就一定会启动 */
    private boolean wakeNeedsLaunch() {
        return isWakeOn(this);
    }
    public static final String KEY_OUT_DIR = "out_dir";
    public static final String KEY_LAST_CLEAN = "last_clean_ms";
    /** 后台模式：true=允许切后台/息屏继续跑；false=只允许前台，切走或熄屏即停任务 */
    public static final String KEY_BG_MODE = "bg_mode";
    /** 内番续番：true（默认）=点「はい」接着用同一批刀续番；false=点「いいえ」不续番，刀直接空出来 */
    public static final String KEY_INNER_KEEP = "naiban_yes";
    private static final long CLEAN_PERIOD_MS = 7L * 24 * 3600 * 1000;   /* 7 天 */

    private final Handler ui = new Handler(Looper.getMainLooper());
    private VdCore core;
    private ImageView ivPreview;
    private FrameLayout previewBox;
    private View navBarView;   /* 底部导航，编辑态要一起变暗 */
    private Bitmap prevBmp;
    private TextView tvPermStorage;
    private boolean remoteOpening = false;  /* 正在进全屏页，不算切后台 */
    private android.content.BroadcastReceiver screenOffRx;

    /* 顶部导航 */
    private final List<View> navPages = new ArrayList<>();
    private final List<TextView> navIcons = new ArrayList<>();
    private final List<TextView> navLabels = new ArrayList<>();

    /* 任务页 */
    private TextView tvChip;
    private final TextView[] mainTabs = new TextView[4];
    private final TextView[] subItems = new TextView[PAGE_COUNT];
    private static boolean remFoldOpen;   /* 设置页「状况到点提醒」折叠区是否展开：只在本次运行内有效 */
    private int curMain = 0, curSub = 0;   /* 打开软件停在任务页时，默认选中「开始唤醒」 */
    private boolean editTasks = false;   /* 「编辑任务」模式：左侧只拖动排序，增删分页在右侧参数栏 */
    private LinearLayout taskEditCard;
    private boolean cfgMgrOpen = false;   /* 右侧是否停在「配置管理」 */

    private LinearLayout[] subPanel = new LinearLayout[PAGE_COUNT];
    private LinearLayout panelHolder;
    /** 右侧参数/编辑面板的滚动容器：刷新清单时保住滚动位置，不跳回顶部 */
    private ScrollView rightScroll;
    private LinearLayout logCard;
    private TextView tvState;
    private LinearLayout logCards;
    private int lastCardsVer = -1;
    private ScrollView logScroll;
    private Button btnStart;
    /** 「开始任务」上一次画的是哪种状态：-1 没画过 / 0 开始任务 / 1 停止任务 */
    private int btnStartState = -1;
    /** 运行中盖在参数页上的锁：参数只在点「开始任务」那一刻读一次，跑起来就不许再改 */
    private final java.util.List<View> lockVeils = new java.util.ArrayList<>();
    private Button btnQuickOpt;
    /** 配置管理：左列入口 + 右侧管理面板 */
    private LinearLayout panelCfgMgr, cfgListBox;
    private LinearLayout panelEditTask, editTaskList;
    /* 当前所在的主页签（0首页/1任务/2设置）与任务页内分页，重建界面时接着停在同一屏 */
    private static int lastNav = 0;
    private static int lastMainTab = 0;
    /* 重建界面前先把三页的滚动位置记下来，重建完原地滚回去（-1 = 不用恢复） */
    private static final int[] PEND_SCROLL = {-1, -1, -1};
    private ScrollView svHome, svSettings;

    private LinearLayout cfgEntryCard;
    private TextView cfgEntryText;

    /* 首页 */
    private TextView tvService, tvPermShizuku, tvPermOverlay, tvPermBattery, tvPermNoti;
    private TextView tvRes, tvVer, tvTpl;
    private AlertDialog quickDlg;
    /** 快捷选项里的「关闭游戏声音」按钮，静音后置灰 */
    private TextView btnMuteQuick;
    private TextView btnServiceAction;
    private boolean serviceOff = false;

    /* 设置页 */
    private TextView tvOutDir, tvCache;
    /** 上一次算出来的「日志与截图」大小；换主题重搭界面时直接用它，避免占位字→真实值跳一下 */
    private static String cacheStatCache = "读取中…";
    private boolean cacheStatBusy = false;
    private Switch swAutoClean;
    private TextView tvAutoCleanSub;

    private boolean lastRunning = false;
    private boolean starting = false;

    /**
     * 限时活动参数拆成「一个活动一套」：老版本四个活动共用 ev_*，
     * 这里把老的共用值搬到「催物連隊戦」自己那套 ev0_* 里，只搬一次（ev0_ 已有值就不动）。
     */
    private void migrateEventParams(SharedPreferences sp) {
        String[] names = {"diff", "team", "chg_cap", "chg_every", "kasou", "rest", "loop",
                "ticket_on", "ticket_num"};
        SharedPreferences.Editor e = null;
        for (String n : names) {
            String oldK = "ev_" + n, newK = "ev0_" + n;
            if (sp.contains(newK)) continue;
            Object v = sp.getAll().get(oldK);
            if (v == null) continue;
            if (e == null) e = sp.edit();
            if (v instanceof Boolean) e.putBoolean(newK, (Boolean) v);
            else if (v instanceof Integer) e.putInt(newK, (Integer) v);
            else if (v instanceof Long) e.putFloat(newK, ((Long) v).floatValue());
            else if (v instanceof Float) e.putFloat(newK, (Float) v);
            else {
                try { e.putFloat(newK, Float.parseFloat(String.valueOf(v).trim())); }
                catch (Throwable ignored) {}
            }
        }
        if (e != null) {
            e.apply();
            VdService.logS("限时活动参数已拆开：旧的共用参数搬到「陸地連隊戦」自己那套（各活动以后互不影响）");
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Crash.install(this);
        VdCore.initOutDir(this);

        INSTANCE = this;
        Theme.load(this);
        usePalette();
        paintSystemBars();

        /* 第一次使用：唤醒方式默认选中「登录本丸」（1），写进配置里以后就不用再猜默认值 */
        SharedPreferences sp0 = getSharedPreferences(PREF, MODE_PRIVATE);
        if (!sp0.contains(KEY_WAKE_MODE)) {
            sp0.edit().putInt(KEY_WAKE_MODE, 1).apply();
            VdService.logS("首次使用：唤醒方式默认选中「登录本丸」");
        }
        migrateEventParams(sp0);
        migratePagesV2(sp0);
        migratePagesV3(sp0);
        try {
            setContentView(buildUi());
        } catch (Throwable t) {
            /* 界面建不起来也不能让 App 直接死：留一个能看的错误页，把原因写到 AutoTR/崩溃记录.txt */
            try { Crash.dump(this, t); } catch (Throwable ignored) {}
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText("界面建不起来，请把 AutoTR/崩溃记录.txt 发给开发者\n\n" + t);
            tv.setTextSize(13);
            tv.setPadding(30, 60, 30, 30);
            setContentView(tv);
            return;
        }

        Crash.reportLast(this);          /* 上次的闪退原因写进日志，界面已经出来了，不挡首帧 */
        refreshHome();
        refreshSettings();
        /* 界面已经建好：把剩下的初始化放到首帧之后再跑，别让启动时先黑一会儿才看到首页 */
        getWindow().getDecorView().post(this::startupRest);
    }

    /** onCreate 剩下那半段：服务、预览、旧文件清理、自动建屏、状态刷新，都在首帧之后才执行 */
    private void startupRest() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            }
            startForegroundService(new Intent(this, VdService.class));
            core = VdService.init(this);

            VdService.SINK = line -> ui.post(() -> appendLog(line));
            attachPreview();
            ivPreview.post(this::attachPreview);

            VdService.logS("界面已连接常驻服务");
            /* 清相册记录、搬课表图这类会走 shell 的活，全部丢到后台，不占首帧 */
            runBg(() -> {
                try { hideImagesFromGallery(); } catch (Throwable ignored) {}
                try { purgeLegacyKeihyo(); } catch (Throwable ignored) {}
                try { purgeGalleryRecords(); } catch (Throwable ignored) {}
                try { purgeCachedSwordImgs(); } catch (Throwable ignored) {}
                try { ensureKeihyoDaily(); } catch (Throwable ignored) {}
            });
            VdService.logS("机型 " + Build.MANUFACTURER + " " + Build.MODEL + " ｜ Android " + Build.VERSION.RELEASE);
            VdService.logS("缓存目录 " + VdCore.OUT_DIR);

            screenOffRx = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context cx, Intent it) {
                    if (getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_BG_MODE, true)) return;
                    if (Pilot.running) {
                        Pilot.stop();
                        VdService.logS("后台模式关闭：屏幕熄灭，已停止任务");
                    }
                }
            };
            registerReceiver(screenOffRx, new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF));

            autoCleanIfDue();
            autoBootOnce();
            tick();
        } catch (Throwable t) {
            VdService.logS("启动初始化出错：" + t);
        }
    }

    /* ======================= 自动清理：7 天一次 ======================= */

    private void autoCleanIfDue() {
        SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        if (!sp.getBoolean(KEY_AUTO_CLEAN, true)) {
            VdService.logS("自动清理已关，本次跳过（要清可以在设置页手动清）");
            return;
        }
        long last = sp.getLong(KEY_LAST_CLEAN, 0);
        long now = System.currentTimeMillis();
        if (last == 0) {                     /* 首次装/升级后没记过时间：只记起点，不动任何缓存 */
            sp.edit().putLong(KEY_LAST_CLEAN, now).apply();
            VdService.logS("自动清理：首次启动，只记 7 天起点，不清任何缓存");
            return;
        }
        if (now - last < CLEAN_PERIOD_MS) {
            long days = (now - last) / (24L * 3600 * 1000);
            VdService.logS("自动清理：距上次只过了 " + days + " 天，没到 7 天，跳过");
            return;
        }
        runBg(() -> {
            try {
                Thread.sleep(600);
                if (core == null) core = VdService.init(this);
                VdService.logS(core.cleanOutput(true));      /* 只清 log/ 与 shot/ 里的报错截图 */
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putLong(KEY_LAST_CLEAN, System.currentTimeMillis()).apply();
                ui.post(this::refreshSettings);
            } catch (Throwable t) {
                VdService.logS("自动清理出错：" + t);
            }
        });
    }

    /** 打开 App 自动建屏（只建虚拟屏，不拉起游戏；拉起游戏归「唤醒」管） */
    private static boolean bootedThisRun = false;

    private void autoBootOnce() {
        if (bootedThisRun) return;
        bootedThisRun = true;
        runBg(() -> {
            try {
                Thread.sleep(900);
                if (core == null) core = VdService.init(this);
                if (!core.shizukuReady()) {
                    VdService.logS("自动建屏跳过：Shizuku 没连上或没授权 → 首页「Shizuku」那行去授权");
                    return;
                }
                if (core.getDisplayId() < 0) {
                    VdService.logS("自动建屏：开始 2772x1280 / dpi 512");
                    if (core.createDisplay()) {
                        VdService.logS("自动建屏完成，把游戏拉进这块屏");
                        VdService.logS("  " + core.revive());   /* 新建的屏是空的，不拉游戏就是一片黑 */
                    }
                } else if (core.gameFocusOnDisplay() == 0) {
                    /* 屏还在、但游戏窗口不在上面（宿主重启/被拉回主屏）：黑屏就是这么来的，拉回来 */
                    Thread.sleep(1200);
                    VdService.logS("这块屏上没有游戏窗口 → 拉回来");
                    VdService.logS("  " + core.revive());
                }
            } catch (Throwable t) {
                VdService.logS("自动建屏出错：" + t);
            }
        });
    }

    /** 读厂商系统版本：小米读 HyperOS/MIUI，华为读 EMUI，OPPO 读 ColorOS，vivo 读 OriginOS… */
    /* ======================= 快捷选项 ======================= */

    private void showQuickDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(C_CARD);
        bg.setCornerRadius(dp(18));
        box.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("快捷选项");
        title.setTextSize(16);
        title.setTextColor(C_TEXT);
        title.setTypeface(null, Typeface.BOLD);
        box.addView(title);

        box.addView(qLabel("快捷操作"));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        r1lp.setMargins(0, dp(8), 0, 0);
        row1.setLayoutParams(r1lp);
        /* U+23FB（电源符号）在部分机型的系统字体里没有字形，会显示成空白；换成弯月 ☾，一定有字 */
        TextView bBlack = quickBtn("\u263E  熄屏挂机", this::doBlackout);
        TextView bLaunch = quickBtn("\u25B6  启动游戏", this::doLaunchGame);
        LinearLayout.LayoutParams w1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        w1.setMargins(0, 0, dp(8), 0);
        bBlack.setLayoutParams(w1);
        bLaunch.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1f));
        row1.addView(bBlack);
        row1.addView(bLaunch);
        box.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        r2lp.setMargins(0, dp(8), 0, 0);
        row2.setLayoutParams(r2lp);
        TextView bMute = quickBtn("\u266A  关闭游戏声音", this::muteOrRestore);
        btnMuteQuick = bMute;
        TextView bTest = quickBtn("\u23F1  熄屏自检", this::selfTestBlackout);
        LinearLayout.LayoutParams w2a = new LinearLayout.LayoutParams(0, dp(44), 1f);
        w2a.setMargins(0, 0, dp(8), 0);
        bMute.setLayoutParams(w2a);
        bTest.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1f));
        row2.addView(bMute);
        row2.addView(bTest);
        box.addView(row2);
        paintMuteBtn();

        View div = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dlp.setMargins(0, dp(12), 0, 0);
        div.setLayoutParams(dlp);
        div.setBackgroundColor(Theme.c(0xFFF0E6EA));
        box.addView(div);

        box.addView(qLabel("自动设置"));
        box.addView(quickToggleRow("游戏启动时关闭游戏声音", Q_MUTE_LAUNCH, true));
        box.addView(quickToggleRow("任务自动结束时关闭游戏", Q_KILL_ON_END, true));

        AlertDialog dlg = new AlertDialog.Builder(this).setView(box).create();
        quickDlg = dlg;
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            dlg.getWindow().setLayout(dp(326), LinearLayout.LayoutParams.WRAP_CONTENT);
        }
        /* 弹窗出场：从 92% 放大淡入，收尾利落 */
        box.setScaleX(0.92f);
        box.setScaleY(0.92f);
        box.setAlpha(0f);
        box.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private TextView qLabel(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(12);
        v.setTextColor(Theme.c(0xFF8C8690));
        v.setPadding(0, dp(12), 0, 0);
        return v;
    }

    private TextView quickBtn(String text, Runnable act) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setTextSize(13);
        b.setTextColor(C_TEXT);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(4), 0, dp(4), 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.c(0xFFFBEEF2));
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), Theme.c(0xFFF0DCE3));
        b.setBackground(g);
        b.setOnClickListener(v -> act.run());
        return b;
    }

    private LinearLayout quickToggleRow(String text, String key, boolean def) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(10), 0, dp(4));

        TextView l = new TextView(this);
        l.setText(text);
        l.setTextSize(13);
        l.setTextColor(C_TEXT);
        r.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView box = new TextView(this);
        box.setGravity(Gravity.CENTER);
        box.setTextSize(12);
        box.setTypeface(null, Typeface.BOLD);
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
        boolean on = getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(key, def);
        box.setSelected(on);
        paintToggleBox(box, on);
        r.addView(box);

        r.setOnClickListener(v -> {
            boolean n = !box.isSelected();
            box.setSelected(n);
            paintToggleBox(box, n);
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(key, n).apply();
            VdService.logS("快捷选项 · " + text + "：" + (n ? "开" : "关"));
        });
        return r;
    }

    private void paintToggleBox(TextView v, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(5));
        if (on) {
            g.setColor(C_MAIN);
            v.setText("\u2713");
            v.setTextColor(Theme.onPrimary());
        } else {
            g.setColor(0x00000000);
            g.setStroke(dp(2), Theme.c(0xFFD8C8CE));
            v.setText("");
        }
        v.setBackground(g);
    }

    /* 熄屏挂机：整屏黑遮罩（模拟锁屏），不再碰屏幕电源 */
    private void doBlackout() {
        VdService.enterBlackoutS(this);
    }

    private void doLaunchGame() {
        runBg(() -> {
            try {
                if (core == null) core = VdService.init(this);
                if (!core.shizukuReady()) {
                    VdService.logS("启动游戏失败：Shizuku 没授权 → 首页「Shizuku」去授权");
                    return;
                }
                if (core.getDisplayId() < 0) {
                    VdService.logS("启动游戏：先建虚拟屏");
                    if (!core.createDisplay()) { VdService.logS("启动游戏失败：建屏没成功"); return; }
                }
                if (getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(Q_MUTE_LAUNCH, true)) {
                    muteMusic("启动游戏");
                    ui.post(this::paintMuteBtn);
                } else {
                    android.media.AudioManager am0 = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    int v0 = am0 == null ? -1 : am0.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                    VdService.logS("启动游戏：「游戏启动时关闭游戏声音」未勾选 → 不动系统音量（当前 " + v0 + "）");
                }
                core.launchGame();
            } catch (Throwable t) {
                VdService.logS("启动游戏出错：" + t);
            }
        });
    }

    /** 静音前的媒体音量，用于手动恢复 */
    private int savedMusicVol = -1;

    /**
     * 关游戏声音：把媒体音量（STREAM_MUSIC）调到 0，并读回实际值写进日志，
     * 方便直接看出到底生效没生效；读回不是 0 就再用 Shizuku 兜底一次。
     */
    private void muteMusic(String why) {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) { VdService.logS("关声音失败（" + why + "）：拿不到 AudioManager"); return; }
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            int before = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (before > 0) savedMusicVol = before;

            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0);
            int after = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            VdService.logS("关闭游戏声音（" + why + "）：媒体音量 " + before + "/" + max + " → " + after + "/" + max
                    + (after == 0 ? " ✔ 已静音" : " ✘ 没静下去"));

            if (after != 0) {
                try {
                    if (core == null) core = VdService.init(this);
                    String r = VdCore.oneLine(core.sh("cmd media_session volume --stream 3 --set 0"));
                    int again = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                    VdService.logS("  兜底：cmd media_session volume --stream 3 --set 0 → " + r
                            + "，读回 " + again + "/" + max + (again == 0 ? " ✔" : " ✘ 仍没静音"));
                } catch (Throwable t) {
                    VdService.logS("  兜底也失败：" + t);
                }
            }
        } catch (Throwable t) {
            VdService.logS("关声音失败（" + why + "）：" + t);
        }
    }

    /** 「关闭游戏声音」按钮变色：已静音=灰，未静音=原粉色 */
    private void paintMuteBtn() {
        final TextView b = btnMuteQuick;
        if (b == null) return;
        boolean muted;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            muted = am != null && am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0;
        } catch (Throwable t) {
            muted = false;
        }
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        if (muted) {
            g.setColor(Theme.c(0xFFECECEC));
            g.setStroke(dp(1), Theme.c(0xFFDEDEDE));
            b.setTextColor(Theme.c(0xFF9A9A9A));
            b.setText("\u266A  开启游戏声音");
        } else {
            g.setColor(Theme.c(0xFFFBEEF2));
            g.setStroke(dp(1), Theme.c(0xFFF0DCE3));
            b.setTextColor(C_TEXT);
            b.setText("\u266A  关闭游戏声音");
        }
        b.setBackground(g);
    }

    /** 手动按钮：已静音就恢复，未静音就静音，方便你自己听效果 */
    private void muteOrRestore() {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (cur > 0) {
                new AlertDialog.Builder(this)
                        .setTitle("\u266A  确认关闭游戏声音？")
                        .setMessage("关闭后系统媒体音量会被调到 0，游戏声音随之静音，按钮变灰；"
                                + "再点一次即可恢复到静音前的音量。\n\n"
                                + "该功能依赖系统音量接口，部分机型可能拦截、或无法自动恢复，"
                                + "若日志里读回不是 0，直接用音量键把媒体音量调到 0 更稳妥。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("仍要静音", (d, w) -> {
                            muteMusic("手动");
                            paintMuteBtn();
                            toast("已静音，再点一次恢复");
                        })
                        .show();
            } else {
                int back = savedMusicVol > 0 ? savedMusicVol : Math.max(1, max / 2);
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, back, 0);
                int now = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                VdService.logS("恢复游戏声音（手动）：媒体音量 0 → " + now + "/" + max
                        + (now > 0 ? " ✔ 已恢复" : " ✘ 没恢复"));
                paintMuteBtn();
                toast("已恢复声音");
            }
        } catch (Throwable t) {
            VdService.logS("切换声音失败：" + t);
        }
    }

    /** 读游戏进程累计 CPU tick（utime+stime） */
    private long gameCpuTicks(VdCore core) {
        try {
            String raw = core.sh("pidof " + VdCore.GAME_PKG);
            /* core.sh 的输出形如 "[0] 12345 67890"，先把退出码前缀剥掉 */
            int rb0 = raw.indexOf(']');
            if (rb0 > 0) raw = raw.substring(rb0 + 1);
            raw = raw.trim();
            if (raw.isEmpty() || raw.startsWith("ERR") || raw.startsWith("没拿到")) return 0;
            String pid = raw.split("\\s+")[0];
            if (!pid.matches("\\d+")) return 0;
            String st = core.sh("cat /proc/" + pid + "/stat 2>/dev/null");
            int rb = st.lastIndexOf(')');
            if (rb < 0) return 0;
            String[] f = st.substring(rb + 2).trim().split("\\s+");
            /* ) 之后第 12、13 个字段是 utime、stime */
            if (f.length < 13) return 0;
            return Long.parseLong(f[11].trim()) + Long.parseLong(f[12].trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 查某个 display 的电源状态（ON/OFF/DOZE…），判断关屏时虚拟屏有没有被一起关掉 */
    private String displayState(VdCore core, int id) {
        try {
            String out = core.sh("dumpsys display | grep -m1 -A6 'mDisplayId=" + id + "'");
            if (out == null || out.trim().isEmpty()) return "没读到";
            String one = out.replace("\n", " ").replaceAll("\\s+", " ");
            int i = one.indexOf("mState=");
            if (i >= 0) return one.substring(i, Math.min(one.length(), i + 40));
            return one.substring(0, Math.min(one.length(), 160));
        } catch (Throwable t) {
            return "读取失败：" + t;
        }
    }

    /**
     * 熄屏自检：点一下直接进黑屏遮罩，边遮边量 60 秒虚拟屏出不出帧，时间到自动退遮罩并给结论。
     * 前 10 秒当基准，后 50 秒观察，全程都在遮罩里，量到的就是挂机时的真实情况。
     */
    private void selfTestBlackout() {
        if (quickDlg != null && quickDlg.isShowing()) quickDlg.dismiss();
        runBg(() -> {
            VdService.logS("===== 熄屏自检开始（60 秒，全程黑屏遮罩）=====");
            VdService svc = VdService.me();
            try {
                if (core == null) core = VdService.init(this);
                if (core.getDisplayId() < 0) {
                    VdService.logS("自检中止：还没有虚拟屏，先点「启动游戏」");
                    toast("先启动游戏再自检");
                    return;
                }
                if (svc == null) { VdService.logS("自检中止：后台服务没起来"); toast("后台服务没起来"); return; }

                VdService.enterBlackoutS(this);
                VdService.logS("自检：已进入熄屏黑屏遮罩，60 秒后自动退出");
                Thread.sleep(2000);

                int f0 = core.frameCount();
                VdService.logS("自检①：基准观察 10 秒（遮罩中），起始帧计数=" + f0);
                Thread.sleep(10000);
                int f1 = core.frameCount();
                int base = f1 - f0;
                VdService.logS("自检①：遮罩中 10 秒出帧 " + base + " 帧（约 " + (base / 10) + " 帧/秒）");

                int prev = f1, after = 0;
                for (int i = 1; i <= 10; i++) {
                    Thread.sleep(5000);
                    int f = core.frameCount();
                    int d = f - prev; prev = f; after += d;
                    VdService.logS(String.format(Locale.US,
                            "自检②：遮罩中第 %d 次采样（%d 秒）本段出帧 %d，累计 %d", i, 10 + i * 5, d, after));
                }

                VdService.logS("自检③：60 秒到，自动退出黑屏遮罩");
                VdService.exitBlackoutS(this);

                double ratio = base > 0 ? after / 50.0 / (base / 10.0) : 1;
                String verdict;
                if (base <= 0 && after <= 0) {
                    verdict = "遮罩期间一帧都没出 → 游戏画面是静止的，或者游戏已经停了。请让游戏停在会动的界面（本丸/战斗）再自检";
                } else if (after <= 2) {
                    verdict = "遮罩期间几乎不出帧（50 秒 " + after + " 帧）→ 挂机会卡住，检查游戏是否被系统冻结";
                } else if (ratio < 0.5) {
                    verdict = String.format(Locale.US, "遮罩期间帧率约为常规的 %.0f%%（50 秒 %d 帧）→ 能跑，但明显变慢",
                            ratio * 100, after);
                } else {
                    verdict = String.format(Locale.US, "遮罩期间帧率还有常规的 %.0f%%（50 秒 %d 帧）→ 熄屏挂机可用",
                            ratio * 100, after);
                }
                VdService.logS("自检结论：" + verdict);
                final String vd = verdict;
                ui.post(() -> new AlertDialog.Builder(this)
                        .setTitle("熄屏自检结果")
                        .setMessage(vd + "\n\n详细数据已写进运行日志「熄屏自检」段落。")
                        .setPositiveButton("知道了", null)
                        .show());
            } catch (Throwable t) {
                VdService.logS("自检出错：" + t);
                try { VdService.exitBlackoutS(this); } catch (Throwable ignored) {}
            }
        });
    }

    private void doQuickShot() {
        runBg(() -> {
            try {
                if (core == null) core = VdService.init(this);
                if (core.getDisplayId() < 0) { VdService.logS("截图失败：还没有虚拟屏"); return; }
                java.io.File f = core.capture("快捷截图.png");
                VdService.logS("截图已存：" + (f == null ? "失败" : f.getAbsolutePath()));
            } catch (Throwable t) {
                VdService.logS("截图出错：" + t);
            }
        });
    }

    /* ======================= 骨架 ======================= */

    /** 资料页开着时，返回键先回网页上一页，回不动了再退到入口，最后才是退出 App */
    @Override
    public void onBackPressed() {
        if (guideOverlay != null && guideOverlay.getVisibility() == View.VISIBLE) {
            /* 看图页没有「网页上一页」可回，直接退出，别先蹦出一个空白页 */
            if (guideIsSchedule) {
                closeGuide();
                return;
            }
            String cur = guideWeb == null ? null : guideWeb.getUrl();
            if (cur == null || cur.startsWith("about:")) {
                closeGuide();
                return;
            }
            if (guideWeb != null && guideWeb.canGoBack()) {
                guideWeb.goBack();
                return;
            }
            closeGuide();
            return;
        }
        super.onBackPressed();
    }

    private View buildUi() {
        /* 先把「上次停在哪一屏」记下来：建页面过程中 pageTask 自己会 switchMain(0)，
           会把 lastMainTab 冲掉，所以这里先取一份 */
        final int wantNav = lastNav, wantMain = lastMainTab;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        FrameLayout body = new FrameLayout(this);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        navPages.add(pageHome());
        navPages.add(pageTask());
        navPages.add(pageSettings());
        for (View v : navPages) {
            v.setVisibility(View.GONE);
            body.addView(v, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        bodyHost = body;
        root.addView(body);
        navBarView = navBar();
        root.addView(navBarView);
        /* 让内容避开系统手势条/导航栏，避免底部按钮被压在导航区下面 */
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int bottom = ins.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
            v.setPadding(0, 0, 0, bottom);
            return ins;
        });
        switchNav(wantNav >= 0 && wantNav < navPages.size() ? wantNav : 0);
        if (wantNav == 1 && wantMain >= 0 && wantMain < 4) switchMain(wantMain);

        /* 换主题重建界面时，把原来那一页的滚动位置照着滚回去，别跳回顶端 */
        final int yHome = PEND_SCROLL[0], yLog = PEND_SCROLL[1], ySet = PEND_SCROLL[2];
        PEND_SCROLL[0] = PEND_SCROLL[1] = PEND_SCROLL[2] = -1;
        final ScrollView sH = svHome, sS = svSettings, sL = logScroll;
        if (yHome >= 0 || yLog >= 0 || ySet >= 0) {
            /* 在第一次绘制之前就滚好，不然会先画一帧顶部内容再跳过去（看着就是闪一下） */
            root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (root.getViewTreeObserver().isAlive()) {
                        root.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    if (yHome >= 0 && sH != null) sH.scrollTo(0, yHome);
                    if (yLog >= 0 && sL != null) sL.scrollTo(0, yLog);
                    if (ySet >= 0 && sS != null) sS.scrollTo(0, ySet);
                    return true;
                }
            });
        }
        return root;
    }

    private View navBar() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setBackgroundColor(C_CARD);
        r.setPadding(0, dp(8), 0, dp(8));
        String[] icons = {"⌂", "▶", "⚙"};
        String[] names = {"首页", "任务", "设置"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView ic = new TextView(this);
            ic.setText(icons[i]);
            ic.setTextSize(22);
            ic.setGravity(Gravity.CENTER);

            TextView lb = new TextView(this);
            lb.setText(names[i]);
            lb.setTextSize(11);
            lb.setGravity(Gravity.CENTER);
            lb.setPadding(0, dp(2), 0, 0);

            col.addView(ic);
            col.addView(lb);
            col.setOnClickListener(v -> {
                if (blockWhenEditing()) return;
                switchNav(idx);
            });
            navIcons.add(ic);
            navLabels.add(lb);
            r.addView(col);
        }
        return r;
    }

    private void switchNav(int idx) {
        lastNav = idx;
        for (int i = 0; i < navPages.size(); i++)
            navPages.get(i).setVisibility(i == idx ? View.VISIBLE : View.GONE);
        for (int i = 0; i < navIcons.size(); i++) {
            int c = i == idx ? C_MAIN : C_IDLE;
            navIcons.get(i).setTextColor(c);
            navLabels.get(i).setTextColor(c);
        }
        if (idx == 0) refreshHome();
        if (idx == 2) refreshSettings();
    }

    /* ======================= 页一：首页 ======================= */

    private View pageHome() {
        ScrollView sv = new ScrollView(this);
        svHome = sv;
        sv.setBackgroundColor(C_BG);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(18));
        sv.addView(c);

        /* 标题行：左边一枚小狐图标，右边 App 名。
           图标主体是正方形，给它 36×34dp 的框，比原来那版大一圈，正好跟 26sp 的标题同高。 */
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(0, 0, 0, dp(12));
        ImageView logo = new ImageView(this);
        logo.setImageResource(LOGO_RES);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        titleRow.addView(logo, new LinearLayout.LayoutParams(dp(36), dp(34)));
        TextView t = new TextView(this);
        t.setText(Seal.brand());
        t.setTextSize(26);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TITLE);
        t.setPadding(dp(8), 0, 0, 0);
        titleRow.addView(t);
        c.addView(titleRow);

        /* 卡片：三项数据 */
        LinearLayout c1 = card();
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        kvRow(c1, "机型", vendorShort() + " " + Build.MODEL);
        tvRes = kvRow(c1, "屏幕分辨率", VdCore.BASE_W + " × " + VdCore.BASE_H);
        kvRow(c1, "安卓版本", "Android " + Build.VERSION.RELEASE);
        tvVer = kvRow(c1, "App 版本", ver);
        tvTpl = kvRow(c1, "识图资源库", "19 个模板");
        c.addView(c1);

        /* 卡片：服务状态 */
        LinearLayout c2 = card();
        /* 标题行：左「服务状态」，右侧靠右对齐显示状态点+文字 */
        LinearLayout t2Row = new LinearLayout(this);
        t2Row.setOrientation(LinearLayout.HORIZONTAL);
        t2Row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t2 = rowTitle("服务状态");
        t2Row.addView(t2, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvService = new TextView(this);
        tvService.setTextSize(13);
        tvService.setGravity(Gravity.END);
        t2Row.addView(tvService, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        c2.addView(t2Row);

        btnServiceAction = new TextView(this);
        btnServiceAction.setTextSize(13);
        btnServiceAction.setGravity(Gravity.CENTER);
        btnServiceAction.setPadding(0, dp(11), 0, dp(11));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(12), 0, 0);
        btnServiceAction.setLayoutParams(blp);
        btnServiceAction.setOnClickListener(v -> toggleService());
        paintServiceBtn();
        c2.addView(btnServiceAction);

        /* 卡片：权限管理 */
        LinearLayout c3 = card();
        c3.addView(rowTitle("权限管理"));
        tvPermShizuku = permRow(c3, "Shizuku 权限", () -> {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                toast("Shizuku 服务没连上：先打开 Shizuku App");
                return;
            }
            if (rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            try { rikka.shizuku.Shizuku.requestPermission(0); } catch (Throwable ignored) {}
        });

        final LinearLayout othersBox = new LinearLayout(this);
        othersBox.setOrientation(LinearLayout.VERTICAL);
        othersBox.setVisibility(View.GONE);
        final TextView foldRow = new TextView(this);
        foldRow.setText("显示其他权限 \u2304");
        foldRow.setTextSize(12);
        foldRow.setTextColor(C_SUB);
        foldRow.setGravity(Gravity.CENTER);
        foldRow.setPadding(0, dp(7), 0, dp(7));
        c3.addView(foldRow);

        tvPermOverlay = permRow(othersBox, "悬浮窗权限", () -> {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
        });
        tvPermStorage = permRow(othersBox, "外部存储权限", () -> {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
            toast("给「所有文件访问」，日志和截图就不依赖 Shizuku 也能存");
        });
        tvPermBattery = permRowVendor(othersBox, "电源管理白名单");
        tvPermNoti = permRow(othersBox, "通知权限", () -> {
            try {
                Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable ignored) {}
        }, false);
        c3.addView(othersBox);

        foldRow.setOnClickListener(v -> {
            boolean open = othersBox.getVisibility() != View.VISIBLE;
            othersBox.setVisibility(open ? View.VISIBLE : View.GONE);
            foldRow.setText(open ? "收起其他权限 \u2303" : "显示其他权限 \u2304");
        });
        c.addView(c3);


        c.addView(c2);

        /* 查看运行日志 */
        LinearLayout c5 = card();
        c5.addView(rowTitle("日志"));
        TextView goLog = new TextView(this);
        goLog.setText("查看运行日志　›");
        goLog.setTextSize(13);
        goLog.setTextColor(C_TEXT);
        goLog.setPadding(0, dp(6), 0, dp(6));
        goLog.setOnClickListener(v -> {
            switchNav(1);
            switchMain(3);
        });
        c5.addView(goLog);
        c.addView(c5);

        return sv;
    }

    private void toggleService() {
        if (!serviceOff) {
            new AlertDialog.Builder(this)
                    .setTitle("关闭所有服务？")
                    .setMessage("会停止脚本、拆掉虚拟屏、停掉前台服务（通知消失）、释放唤醒锁，"
                            + "并把自动锁屏时间还原成 60 秒。\n\n游戏进程不会被杀，四项权限也不受影响。"
                            + "想再跑，点「恢复所有服务」就行。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认关闭", (d, w) -> {
                        serviceOff = true;
                        runBg(() -> {
                            try {
                                Pilot.stop();
                                stopService(new Intent(this, VdService.class));
                                VdService.logS("已关闭所有服务（虚拟屏已拆、通知已撤）");
                            } catch (Throwable t) {
                                VdService.logS("关闭出错：" + t);
                            }
                        });
                        paintServiceBtn();
                        refreshHome();
                    })
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("恢复所有服务？")
                    .setMessage("会重新建虚拟屏、起前台服务、拿回唤醒锁，并把自动锁屏时间设成不超时。\n\n不会自动开始刷图。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认恢复", (d, w) -> {
                        serviceOff = false;
                        startForegroundService(new Intent(this, VdService.class));
                        core = VdService.init(this);
                        runBg(() -> {
                            try {
                                Thread.sleep(500);
                                if (core.getDisplayId() < 0) core.createDisplay();
                            } catch (Throwable ignored) {}
                        });
                        paintServiceBtn();
                        refreshHome();
                    })
                    .show();
        }
    }

    private void paintServiceBtn() {
        if (btnServiceAction == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        if (serviceOff) {
            g.setColor(0x00FFFFFF);
            g.setStroke(dp(2), C_MAIN);
            btnServiceAction.setText("恢复所有服务");
            btnServiceAction.setTextColor(C_MAIN_D);
        } else {
            g.setColor(0x00FFFFFF);
            g.setStroke(dp(2), C_BAD);
            btnServiceAction.setText("关闭所有服务");
            btnServiceAction.setTextColor(C_BAD);
        }
        btnServiceAction.setBackground(g);
        btnServiceAction.setTypeface(null, Typeface.BOLD);
    }

    private void refreshHome() {
        if (tvService == null) return;
        boolean sh = false, disp = false;
        try { sh = core != null && core.shizukuReady(); } catch (Throwable ignored) {}
        try { disp = core != null && core.getDisplayId() >= 0; } catch (Throwable ignored) {}

        String why = !sh ? "Shizuku 未授权" : (!disp ? "虚拟屏未建" : null);
        boolean ready = !serviceOff && why == null;
        tvService.setText((ready ? "● 就绪" : "● 未就绪" + (why == null ? " · 服务已关闭" : " · " + why)));
        tvService.setTextColor(ready ? C_OK : C_BAD);

        setPerm(tvPermShizuku, sh);
        boolean ov = Settings.canDrawOverlays(this);
        setPerm(tvPermOverlay, ov);
        boolean bat;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            bat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) { bat = false; }
        setPerm(tvPermBattery, bat);
        boolean noti;
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            noti = nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) { noti = false; }
        setPerm(tvPermNoti, noti);
        boolean st;
        try { st = android.os.Environment.isExternalStorageManager(); } catch (Throwable t) { st = false; }
        setPerm(tvPermStorage, st);

        if (tvRes != null) tvRes.setText(VdCore.BASE_W + " × " + VdCore.BASE_H);
        paintServiceBtn();
    }

    private void setPerm(TextView t, boolean ok) {
        if (t == null) return;
        t.setText(ok ? "已授权" : "去授权 ›");
        t.setTextColor(ok ? C_OK : C_BAD);
    }

    private TextView permRow(LinearLayout parent, String name, Runnable onClick) {
        return permRow(parent, name, onClick, true);
    }

    /* 电源管理白名单：名称 + 「厂商设置」文字 + 状态 */
    private TextView permRowVendor(LinearLayout parent, String name) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(9), 0, dp(9));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView l = new TextView(this);
        l.setText(name);
        l.setTextSize(13);
        l.setTextColor(C_TEXT);
        col.addView(l);
        TextView sub = new TextView(this);
        sub.setText(vendorShort() + " · " + vendorOs() + " 专属步骤");
        sub.setTextSize(11);
        sub.setTextColor(C_SUB);
        sub.setPadding(0, dp(1), 0, 0);
        col.addView(sub);
        r.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView vendor = new TextView(this);
        vendor.setText("厂商设置");
        vendor.setTextSize(12);
        vendor.setTextColor(C_MAIN_D);
        vendor.setPadding(0, 0, dp(10), 0);
        vendor.setOnClickListener(v -> showVendorDialog());
        r.addView(vendor);

        TextView val = new TextView(this);
        val.setTextSize(12);
        r.addView(val);

        r.setOnClickListener(v -> showVendorDialog());
        parent.addView(r);
        parent.addView(divider());
        return val;
    }

    /* ===== 厂商后台设置：按机型识别品牌，给出对应步骤 + 对应跳转 ===== */

    private String vendorKey() {
        String b = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL).toLowerCase();
        if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) return "xiaomi";
        if (b.contains("huawei") || b.contains("honor")) return "huawei";
        if (b.contains("oppo") || b.contains("oneplus") || b.contains("realme")) return "oppo";
        if (b.contains("vivo") || b.contains("iqoo")) return "vivo";
        if (b.contains("samsung")) return "samsung";
        if (b.contains("meizu")) return "meizu";
        if (b.contains("zte") || b.contains("nubia") || b.contains("redmagic")) return "zte";
        if (b.contains("lenovo") || b.contains("motorola")) return "lenovo";
        return "other";
    }

    private String vendorShort() {
        switch (vendorKey()) {
            case "xiaomi": return "小米";
            case "huawei": return "华为";
            case "oppo": return "OPPO";
            case "vivo": return "vivo";
            case "samsung": return "三星";
            case "meizu": return "魅族";
            case "zte": return "中兴";
            case "lenovo": return "联想";
            default: return "通用";
        }
    }

    private String vendorOs() {
        switch (vendorKey()) {
            case "xiaomi": return "HyperOS / MIUI";
            case "huawei": return "HarmonyOS / EMUI";
            case "oppo": return "ColorOS";
            case "vivo": return "OriginOS";
            case "samsung": return "One UI";
            case "meizu": return "Flyme";
            case "zte": return "MyOS";
            case "lenovo": return "ZUI / MyUI";
            default: return "Android 原生";
        }
    }

    private String vendorSteps() {
        switch (vendorKey()) {
            case "xiaomi":
                return "① 应用详情 → 省电策略 → 选「无限制」\n"
                     + "② 应用详情 → 自启动 → 打开开关\n"
                     + "③ 应用详情 → 权限 → 后台弹出界面 → 允许\n"
                     + "④ 手机管家 → 电池 → 锁屏后清理内存 → 选「从不」";
            case "huawei":
                return "① 手机管家 → 应用启动管理 → 本应用改为「手动管理」\n"
                     + "② 把「自启动」「关联启动」「后台活动」三项都勾上\n"
                     + "③ 设置 → 电池 → 更多电池设置 → 关闭「休眠时始终保持网络连接」的限制\n"
                     + "④ 应用详情 → 耗电详情 → 允许后台活动";
            case "oppo":
                return "① 应用详情 → 耗电管理 → 选「允许完全后台行为」\n"
                     + "② 关闭「智能后台冻结」「睡眠待机优化」\n"
                     + "③ 应用详情 → 自启动 → 打开开关\n"
                     + "④ 设置 → 电池 → 应用速冻 → 把本应用移出速冻名单";
            case "vivo":
                return "① 应用详情 → 电池 → 后台耗电管理 → 选「允许后台高耗电」\n"
                     + "② i管家 → 应用管理 → 权限管理 → 自启动 → 打开本应用\n"
                     + "③ i管家 → 应用管理 → 权限管理 → 后台弹出界面 → 允许\n"
                     + "④ 设置 → 电池 → 后台耗电管理 → 本应用设为「不限制」";
            case "samsung":
                return "① 设置 → 电池 → 后台使用限制 → 把本应用从「休眠应用」中移除\n"
                     + "② 关闭「自动优化」（自动把未使用应用置为休眠）\n"
                     + "③ 应用详情 → 电池 → 选「不受限制」\n"
                     + "④ 最近任务 → 长按本应用卡片 → 锁定，避免一键清理带走";
            case "meizu":
                return "① 手机管家 → 权限管理 → 自启动 → 打开本应用\n"
                     + "② 手机管家 → 电量管理 → 待机耗电管理 → 允许后台运行\n"
                     + "③ 应用详情 → 权限 → 后台弹出界面 → 允许\n"
                     + "④ 设置 → 电量管理 → 关闭「智能后台省电」";
            case "zte":
                return "① 设置 → 电池 → 应用耗电管理 → 本应用设为「允许后台运行」\n"
                     + "② 应用详情 → 自启动 → 打开开关\n"
                     + "③ 关闭「智能省电」「待机优化」\n"
                     + "④ 最近任务 → 锁定本应用卡片";
            case "lenovo":
                return "① 设置 → 电池 → 应用耗电管理 → 本应用不受限制\n"
                     + "② 应用详情 → 自启动 → 打开开关\n"
                     + "③ 关闭「后台智能省电」「深度休眠」\n"
                     + "④ 最近任务 → 锁定本应用卡片";
            default:
                return "① 设置 → 电池 → 本应用 → 关闭省电优化 / 选「不限制」\n"
                     + "② 若有「自启动」「后台弹出界面」开关，一并打开\n"
                     + "③ 最近任务 → 锁定本应用卡片，避免一键清理带走\n"
                     + "④ 应用详情 → 耗电管理 → 允许后台活动";
        }
    }

    /* 该品牌是否有已知的自启动管理页（没有就给电池优化页） */
    private boolean vendorHasAutoStart() {
        String k = vendorKey();
        return !("samsung".equals(k) || "lenovo".equals(k) || "other".equals(k));
    }

    private void showVendorDialog() {
        boolean bat;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            bat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) { bat = false; }

        String head = "识别到机型：" + Build.MANUFACTURER + " " + Build.MODEL
                + "（" + vendorShort() + " · " + vendorOs() + "）\n"
                + (bat ? "电池白名单：已加入 ✓\n" : "电池白名单：未加入\n")
                + "\n按下面 4 步设置，设完再回来点「已授权」：\n";

        new AlertDialog.Builder(this)
                .setTitle("厂商后台设置")
                .setMessage(head + vendorSteps())
                .setPositiveButton(vendorHasAutoStart() ? "打开自启动页" : "电池设置",
                        (d, w) -> { if (vendorHasAutoStart()) openAutoStartPage(); else openBatteryOpt(); })
                .setNeutralButton("应用详情", (d, w) -> openAppDetail())
                .setNegativeButton("关闭", null)
                .show();
        VdService.logS("厂商后台设置：品牌 " + vendorShort() + " / " + vendorOs()
                + "，电池白名单 " + (bat ? "已加入" : "未加入"));
    }

    private void openAppDetail() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private void openBatteryOpt() {
        try {
            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) { openAppDetail(); }
    }

    /* 按机型给自启动页候选组件，逐个试，全失败再回退应用详情 */
    private void openAutoStartPage() {
        String[][] m;
        switch (vendorKey()) {
            case "xiaomi":
                m = new String[][]{
                        {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                        {"com.miui.securitycenter", "com.miui.powercenter.PowerSettings"}
                };
                break;
            case "huawei":
                m = new String[][]{
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                        {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}
                };
                break;
            case "oppo":
                m = new String[][]{
                        {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                        {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
                        {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                        {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"}
                };
                break;
            case "vivo":
                m = new String[][]{
                        {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                        {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"},
                        {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity"}
                };
                break;
            case "meizu":
                m = new String[][]{
                        {"com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"},
                        {"com.meizu.safe", "com.meizu.safe.security.SecureMainActivity"}
                };
                break;
            case "zte":
                m = new String[][]{
                        {"cn.nubia.security2", "cn.nubia.security2.activity.PowerSavingActivity"},
                        {"com.zte.zdm", "com.zte.zdm.activity.ZdmMainActivity"}
                };
                break;
            default:
                m = new String[][]{
                        {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                        {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                        {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                        {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"}
                };
        }
        for (String[] p : m) {
            try {
                Intent i = new Intent();
                i.setComponent(new android.content.ComponentName(p[0], p[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Throwable ignored) {}
        }
        toast("这台机型没有公开的自启动页，已跳到应用详情");
        openAppDetail();
    }

    private TextView permRow(LinearLayout parent, String name, Runnable onClick, boolean line) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(9), 0, dp(9));

        TextView l = new TextView(this);
        l.setText(name);
        l.setTextSize(13);
        l.setTextColor(C_TEXT);
        r.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setTextSize(12);
        r.addView(v);
        r.setOnClickListener(x -> onClick.run());
        parent.addView(r);
        if (line) parent.addView(divider());
        return v;
    }

    /* ======================= 页二：任务 ======================= */

    /** 把卡片上可能残留的动画状态清干净：放大、阴影、位移、透明度 */
    private void resetCardVisuals(android.view.ViewGroup box) {
        if (box == null) return;
        for (int i = 0; i < box.getChildCount(); i++) {
            View c = box.getChildAt(i);
            c.animate().cancel();
            c.setScaleX(1f);
            c.setScaleY(1f);
            c.setAlpha(1f);
            c.setTranslationY(0f);
            try { c.setElevation(0f); c.setTranslationZ(0f); } catch (Throwable ignored) {}
        }
    }

    /** 只从左列第 3 格起按当前顺序补卡片（前两格是「开始唤醒」「编辑任务」入口） */
    private void buildSubCards(LinearLayout left) {
        for (int i = 0; i < PAGE_COUNT; i++) {
            subCards[i] = null;
            subItems[i] = null;
            subBoxes[i] = null;
        }
        java.util.List<Integer> pages = cfgPages();
        for (int k = 0; k < pages.size(); k++) {
            final int idx = pages.get(k);
            if (pageGone(idx)) continue;

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(8), dp(7), dp(5), dp(7));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.setMargins(0, dp(4), 0, dp(4));
            item.setLayoutParams(ilp);

            final TextView cb = new TextView(this);
            cb.setGravity(Gravity.CENTER);
            cb.setTextSize(13);
            cb.setTypeface(null, Typeface.BOLD);
            cb.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
            cb.setSelected(idx == 0 ? isWakeOn(this)
                    : getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(chkKey(idx), false));
            cb.setOnClickListener(v -> {
                boolean on = !cb.isSelected();
                cb.setSelected(on);
                paintSubItem(idx);
                if (idx == 0) {
                    getSharedPreferences(PREF, MODE_PRIVATE).edit()
                            .putBoolean(KEY_WAKE, on).apply();
                    hotSaveCfg();
                    VdService.logS("唤醒：" + (on ? "开（开始任务时会拉起游戏）"
                            : "关（不拉起游戏，自己先把游戏开到本丸）") + "（已热保存）");
                } else {
                    getSharedPreferences(PREF, MODE_PRIVATE).edit()
                            .putBoolean(chkKey(idx), on).apply();
                    hotSaveCfg();
                    VdService.logS("分页勾选：" + PAGE_NAMES[idx] + " = " + (on ? "开" : "关") + "（已热保存）");
                }
            });

            if (editTasks) {           /* 编辑模式下勾选框也让位给拖动，避免吃掉手势 */
                cb.setOnClickListener(null);
                cb.setClickable(false);
            }

            TextView t = new TextView(this);
            t.setText(PAGE_NAMES[idx]);
            t.setTextSize(14.5f);
            t.setSingleLine(true);
            t.setMaxLines(1);
            t.setIncludeFontPadding(false);
            t.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMargins(dp(7), 0, 0, 0);
            t.setLayoutParams(tlp);

            item.addView(cb);
            item.addView(t);
            if (!editTasks) item.setOnClickListener(v -> {
                if (blockWhenEditing()) return;
                switchSub(idx);
            });
            item.setTag(Integer.valueOf(idx));      /* 记住代表哪个分页，拖动后依然有效 */

            subItems[idx] = t;
            subCards[idx] = item;
            subBoxes[idx] = cb;
            /* 新卡片一律标准大小、无阴影、无位移 */
            item.setScaleX(1f);
            item.setScaleY(1f);
            item.setAlpha(1f);
            item.setTranslationY(0f);
            left.addView(item);
        }
    }


    private View pageTask() {
        /* 重建任务页时必须清空上一次挂进列表的子页面，否则索引错位、内容区会全空 */
        bodyViews.clear();
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(C_BG);
        c.setPadding(dp(12), dp(10), dp(12), dp(4));

        /* 预览 + 状态胶囊 + 全屏按钮 */
        FrameLayout box = new FrameLayout(this);
        previewBox = box;
        ivPreview = new ImageView(this);
        ivPreview.setBackgroundColor(Theme.c(0xFF0E0E12));
        ivPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(ivPreview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));


        tvChip = new TextView(this);
        tvChip.setTextSize(11);
        tvChip.setTextColor(Color.WHITE);
        tvChip.setPadding(dp(22), dp(5), dp(12), dp(5));
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(0xCC000000);
        chipBg.setCornerRadius(dp(14));
        tvChip.setBackground(chipBg);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.setMargins(0, dp(8), dp(10), 0);
        box.addView(tvChip, clp);
        paintChip("待机中", C_IDLE);

        TextView fs = new TextView(this);
        fs.setText("⛶");
        fs.setTextSize(16);
        fs.setTextColor(Color.WHITE);
        fs.setGravity(Gravity.CENTER);
        GradientDrawable fsBg = new GradientDrawable();
        fsBg.setColor(0x99000000);
        fsBg.setCornerRadius(dp(18));
        fs.setBackground(fsBg);
        /* 全屏入口挪到左下角：原来在右下角，正好压在游戏右下的いざ出陣／目録那一列，
           看着挡键、也不方便（用户 2026-12-26 要求）。 */
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(36), dp(36),
                Gravity.BOTTOM | Gravity.START);
        flp.setMargins(dp(10), 0, 0, dp(10));
        fs.setOnClickListener(v -> {
            if (core == null || core.getDisplayId() < 0) {
                toast("还没有虚拟屏，先在首页看服务状态");
                return;
            }
            remoteOpening = true;
            startActivity(new Intent(this, RemoteActivity.class));
        });
        box.addView(fs, flp);

        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(170));
        box.setLayoutParams(boxLp);
        c.addView(box);

        /* 主分页 */
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(0, dp(12), 0, dp(6));
        String[] mt = {"一键挂机", "本丸内務", "资料查询", "运行日志"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView t = new TextView(this);
            t.setText(mt[i]);
            t.setTextSize(15);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(4), 0, dp(4));

            View line = new View(this);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(40), dp(3));
            line.setLayoutParams(llp);
            GradientDrawable lg = new GradientDrawable();
            lg.setColor(C_MAIN);
            lg.setCornerRadius(dp(2));
            line.setBackground(lg);

            col.addView(t);
            col.addView(line);
            col.setOnClickListener(v -> {
                if (blockWhenEditing()) return;
                switchMain(idx);
            });
            mainTabs[i] = t;
            tabsLine[i] = line;
            tabRow.addView(col);
        }
        c.addView(tabRow);

        /* 内容区：整块接管左右滑动，滑动即切换上方四个类别 */
        SwipeBody body = new SwipeBody(this);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        /* 顺序必须和上方 mt 一致：0 一键挂机 / 1 本丸内務 / 2 资料查询 / 3 日志 */
        body.addView(pageHangup());
        /* 第二个类别就是「本丸内務」：台账那套资源 / 貨幣 / 札 / 補給 收进它的物品页，
           上面再加刀剑、刀装、状况三页，页首、在办条、刷新都在这一页里 */
        body.addView(Neimu.page(this));
        body.addView(pageGuide());
        body.addView(pageLog());
        for (int i = 0; i < 4; i++) {
            body.getChildAt(i).setVisibility(View.GONE);
            bodyViews.add(body.getChildAt(i));
        }
        c.addView(body);

        /* 底部：开始任务 + 快捷选项 */
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        /* 按钮自带落影，容器不能再裁子视图，否则影子会在底边被切平 */
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        bottom.setPadding(0, dp(7), 0, dp(7));

        btnStart = new Button(this);
        btnStartState = -1;      /* 新按钮，让 paintStartBtn 重新画一遍 */
        btnStart.setText("开始任务");
        btnStart.setTextSize(16);
        btnStart.setAllCaps(false);
        btnStart.setTypeface(null, Typeface.BOLD);
        btnStart.setTextColor(Theme.onPrimary());
        btnStart.setBackground(new SoftButton(C_MAIN, dp(13)));
        btnStart.setMinHeight(0);
        btnStart.setMinimumHeight(0);
        btnStart.setMinimumWidth(0);
        btnStart.setGravity(Gravity.CENTER);
        btnStart.setPadding(dp(6), 0, dp(6), 0);
        /* 立体皮肤 + 按下反馈：下沉 1dp、落影收没、底色压暗；抬手 160ms 回弹 */
        btnStart.setElevation(0f);
        btnStart.setTranslationZ(dp(2));
        btnStart.setStateListAnimator(null);
        bindPressMotion(btnStart);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        blp.setMargins(0, 0, dp(10), 0);
        btnStart.setLayoutParams(blp);
        btnStart.setOnClickListener(v -> {
            if (blockWhenEditing()) return;
            togglePilot();
        });
        bottom.addView(btnStart);

        Button quick = new Button(this);
        quick.setText("快捷选项");
        quick.setTextSize(13);
        quick.setAllCaps(false);
        quick.setTextColor(C_TEXT);
        GradientDrawable bg2 = new GradientDrawable();
        bg2.setColor(C_CARD);
        bg2.setCornerRadius(dp(14));
        bg2.setStroke(dp(1), Theme.c(0xFFE3DCDE));
        quick.setBackground(bg2);
        quick.setMinHeight(0);
        quick.setMinimumHeight(0);
        quick.setMinWidth(0);
        quick.setMinimumWidth(0);
        quick.setGravity(Gravity.CENTER);
        quick.setStateListAnimator(null);
        quick.setElevation(0f);
        quick.setPadding(dp(16), 0, dp(16), 0);
        /* 宽度保持原样按文字自动撑开，只把高度和「开始任务」对齐成 46dp */
        quick.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)));
        btnQuickOpt = quick;
        quick.setOnClickListener(v -> {
            if (blockWhenEditing()) return;
            pulseView(quick);
            ui.postDelayed(this::showQuickDialog, 90);   /* 先让它弹一下，再出弹窗 */
        });
        bottom.addView(quick);
        c.addView(bottom);

        switchMain(0);
        return c;
    }

    /**
     * 内容区手势容器：四个类别之间左右滑动切换，整页跟手拖动。
     * 拖动时当前页与目标页同屏并列、跟随手指位移；松手按位移与速度决定「切换」还是「回弹」，
     * 切换完成才落到最终页，避免生硬跳页。
     * 只有明确横向滑动（左右位移远大于上下）时才抢手势，纵向滚动、卡片拖动排序都不受影响。
     */
    private class SwipeBody extends FrameLayout {
        private float x0, y0, w;
        private boolean horiz, moving;
        private int from = -1, to = -1;
        private View cur, nxt;

        SwipeBody(Context c) { super(c); }

        private void abort() {
            horiz = false; moving = false; from = -1; to = -1;
            if (cur != null) { cur.animate().cancel(); cur.setTranslationX(0f); }
            if (nxt != null) { nxt.animate().cancel(); nxt.setTranslationX(0f); }
            restore();
            cur = null; nxt = null;
        }

        /** 拖动结束后的收尾：把参与拖动的两页还原成「只有当前页可见」的状态 */
        private void restore() {
            for (int i = 0; i < bodyViews.size(); i++) {
                View bv = bodyViews.get(i);
                bv.setTranslationX(0f);
                bv.setAlpha(1f);
                bv.setVisibility(i == curMain ? View.VISIBLE : View.GONE);
            }
        }

        private void startDrag(int target, int dir) {
            moving = true;
            from = curMain; to = target;
            w = Math.max(1, getWidth());
            cur = bodyViews.get(from);
            nxt = bodyViews.get(to);
            cur.animate().cancel(); nxt.animate().cancel();
            cur.setTranslationX(0f); cur.setAlpha(1f); cur.setVisibility(View.VISIBLE);
            nxt.setAlpha(1f); nxt.setVisibility(View.VISIBLE);
            nxt.setTranslationX(dir > 0 ? w : -w);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!moving) { x0 = e.getX(); y0 = e.getY(); horiz = false; }
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (horiz) return true;
                    float dx = e.getX() - x0, dy = e.getY() - y0;
                    if (Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                        int dir = dx < 0 ? 1 : -1;            /* 手指向左 = 去右邻类别 */
                        int idx = curMain + dir;
                        if (idx < 0 || idx >= bodyViews.size()) return false;   /* 到头了，不接管 */
                        if (blockWhenEditing()) return false;
                        startDrag(idx, dir);
                        horiz = true;
                        return true;    /* 认下这一指横向滑动，后续事件交给下面 onTouchEvent */
                    }
                    break;
                }
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int dir = (to > from) ? 1 : -1;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE: {
                    if (!moving || cur == null) break;
                    float dx = e.getX() - x0;
                    /* 到头再往回拉时给一点阻尼，避免整页飞出去 */
                    cur.setTranslationX(dx);
                    nxt.setTranslationX((dir > 0 ? w : -w) + dx);
                    break;
                }
                case MotionEvent.ACTION_UP: {
                    if (!moving || cur == null) { horiz = false; break; }
                    float dx = e.getX() - x0;
                    boolean commit = Math.abs(dx) > w * 0.22f;
                    settle(commit);
                    break;
                }
                case MotionEvent.ACTION_CANCEL:
                    if (moving) settle(false);
                    else horiz = false;
                    break;
            }
            return true;
        }

        /** commit=true 滑到目标页；false 弹回原页。两者都是同一段缓动，不跳变 */
        private void settle(final boolean commit) {
            final int dir = (to > from) ? 1 : -1;
            final float endCur = commit ? -dir * w : 0f;
            final float endNxt = commit ? 0f : (dir > 0 ? w : -w);
            final View c0 = cur, n0 = nxt;
            moving = false; horiz = false;
            c0.animate().translationX(endCur).setDuration(230).start();
            n0.animate().translationX(endNxt).setDuration(230).withEndAction(new Runnable() {
                public void run() {
                    cur = null; nxt = null;
                    c0.setTranslationX(0f); n0.setTranslationX(0f);
                    if (commit) switchMain(to, 0, false);   /* 不做淡入，拖动已经把页带到位 */
                    else restore();
                }
            }).start();
        }
    }

    private final View[] tabsLine = new View[4];
    private final LinearLayout[] subCards = new LinearLayout[PAGE_COUNT];
    private final TextView[] subBoxes = new TextView[PAGE_COUNT];
    /** 任务页左列容器与它的滚动条：增删、排序后只重建卡片，不整页重画 */
    private LinearLayout taskLeftBox;
    private ScrollView taskLeftScroll;
    private final List<View> bodyViews = new ArrayList<>();

    private void switchMain(int idx) { switchMain(idx, 0, true); }

    private void switchMain(int idx, int slide) { switchMain(idx, slide, true); }

    /** slide：1=手指向左滑（切到右邻类别），-1=向右滑，0=点标题栏切换（不做位移）
     *  anim=false 时直接落位（滑动切换已经用拖动动画把页带到位，不能再叠一层淡入） */
    private void switchMain(int idx, int slide, boolean anim) {
        curMain = idx;
        lastMainTab = idx;
        String[] mt = {"一键挂机", "本丸内務", "资料查询", "运行日志"};
        for (int i = 0; i < 4; i++) {
            boolean on = i == idx;
            mainTabs[i].setText(mt[i]);
            mainTabs[i].setTextColor(on ? C_MAIN_D : Theme.c(0xFF484448));
            mainTabs[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            tabsLine[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }
        for (int i = 0; i < bodyViews.size(); i++) {
            View bv = bodyViews.get(i);
            boolean on = i == idx;
            bv.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) {
                bv.animate().cancel();
                if (!anim) {
                    bv.setAlpha(1f);
                    bv.setTranslationX(0f);
                } else {
                    bv.setTranslationX(slide == 0 ? 0 : slide * dp(30));
                    bv.setAlpha(0f);
                    bv.animate().alpha(1f).translationX(0f).setDuration(190).start();
                }
            }
        }
        if (idx == 3) refreshLogText();
    }

    /** 拖动换位时让受影响的卡片补一段平滑位移动画 */
    private void swapTo(final LinearLayout container, final View item, int to) {
        java.util.Map<View, Integer> oldTops = new java.util.HashMap<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            View c = container.getChildAt(i);
            oldTops.put(c, c.getTop());
        }
        android.view.ViewGroup.LayoutParams lp2 = item.getLayoutParams();
        container.removeView(item);
        container.addView(item, to, lp2);
        final java.util.Map<View, Integer> tops = oldTops;
        container.postOnAnimation(new Runnable() {
            public void run() {
                for (java.util.Map.Entry<View, Integer> en : tops.entrySet()) {
                    View c = en.getKey();
                    if (c.getParent() != container) continue;
                    int dy = en.getValue() - c.getTop();
                    if (Math.abs(dy) < 1) { c.setTranslationY(0); continue; }
                    c.setTranslationY(dy);
                    c.animate().translationY(0f).setDuration(170).start();
                }
            }
        });
    }

    /** 容器级拖动排序：整列统一接管手势，卡片本身不消费触摸，最稳。
     *  拖动时卡片跟手悬浮、其他卡片让位，松手才换序保存。 */
    private void attachDragContainer(final android.widget.ScrollView sc, final LinearLayout container) {
        container.setOnTouchListener(new android.view.View.OnTouchListener() {
            float downY, dy;
            View item;
            boolean dragging, moved;   /* moved：真的拖动过（按下去只拎起、没移动就不改顺序） */
            int fromIdx, targetIdx, slot;
            final java.util.Map<View, Integer> tops = new java.util.HashMap<>();
            /* 记住每张卡片「想要停在哪」，避免手指每动一帧就重启一次动画（这是卡顿的根因） */
            final java.util.Map<View, Integer> wantOff = new java.util.HashMap<>();

            View cardAt(float rawY) {
                int[] loc = new int[2];
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    if (!(c.getTag() instanceof Integer)) continue;
                    c.getLocationOnScreen(loc);
                    if (rawY >= loc[1] && rawY <= loc[1] + c.getHeight()) return c;
                }
                return null;
            }

            void startDrag(View it) {
                item = it;
                dragging = true;
                dy = 0;
                fromIdx = container.indexOfChild(it);
                targetIdx = fromIdx;
                ViewGroup.LayoutParams lp = it.getLayoutParams();
                int m = 0;
                if (lp instanceof LinearLayout.LayoutParams) {
                    m = ((LinearLayout.LayoutParams) lp).topMargin
                            + ((LinearLayout.LayoutParams) lp).bottomMargin;
                }
                slot = it.getHeight() + m;
                tops.clear();
                wantOff.clear();
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    tops.put(c, c.getTop());
                }
                try { it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) {}
                /* 拎起来：带回弹的放大 + 阴影浮起，150ms 过渡 */
                it.animate().scaleX(1.06f).scaleY(1.06f).alpha(0.97f)
                        .setDuration(150)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f))
                        .start();
                try {
                    it.setTranslationZ(dp(4));
                    android.animation.ObjectAnimator.ofFloat(it, "elevation", 0f, dp(14))
                            .setDuration(150).start();
                } catch (Throwable ignored) {}
                VdService.logS("编辑任务：抓起第 " + fromIdx + " 张卡片（悬浮跟手，可跨多行）");
            }

            void moveDrag(float rawY) {
                dy = rawY - downY;
                item.setTranslationY(dy);
                int myCenter = item.getTop() + item.getHeight() / 2 + (int) dy;
                int count = 0;
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    if (c == item || !(c.getTag() instanceof Integer)) continue;
                    Integer t = tops.get(c);
                    if (t == null) continue;
                    if (t + c.getHeight() / 2 < myCenter + dp(8)) count++;   /* 提前 8dp 让位，更跟手 */
                }
                int t = Math.max(2, Math.min(container.getChildCount() - 1, 2 + count));
                targetIdx = t;
                for (int i = 2; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    if (c == item) continue;
                    int off = 0;
                    if (fromIdx < targetIdx && i > fromIdx && i <= targetIdx) off = -slot;
                    else if (fromIdx > targetIdx && i >= targetIdx && i < fromIdx) off = slot;
                    Integer want = wantOff.get(c);
                    if (want != null && want == off) continue;      /* 目标没变就不重启动画 */
                    wantOff.put(c, off);
                    c.animate().cancel();
                    c.animate().translationY(off).setDuration(85)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                            .start();
                }
            }

            void autoScroll(float rawY) {
                int[] loc = new int[2];
                sc.getLocationOnScreen(loc);
                int top = loc[1], bottom = loc[1] + sc.getHeight();
                if (rawY < top + dp(56)) sc.smoothScrollBy(0, -dp(8));
                else if (rawY > bottom - dp(56)) sc.smoothScrollBy(0, dp(8));
            }

            void clearVisual() {
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    c.animate().translationY(0f).setDuration(140).start();
                }
                try { item.setElevation(0); item.setTranslationZ(0); } catch (Throwable ignored) {}
                item.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start();
            }

            /** 只拎起没移动，或手势被打断：原样放回去 */
            void settleBack() {
                if (item == null) return;
                item.animate().cancel();
                item.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(160)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                        .start();
                try {
                    android.animation.ObjectAnimator.ofFloat(item, "elevation", item.getElevation(), 0f)
                            .setDuration(160).start();
                } catch (Throwable ignored) {}
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    if (c == item) continue;
                    c.animate().cancel();
                    c.animate().translationY(0f).setDuration(160).start();
                }
                wantOff.clear();
                VdService.logS("编辑任务：放回原位（顺序未改）");
            }

            void drop() {
                Integer moving = (Integer) item.getTag();
                java.util.List<Integer> visible = new java.util.ArrayList<>();
                for (int i = 0; i < container.getChildCount(); i++) {
                    Object tag = container.getChildAt(i).getTag();
                    if (tag instanceof Integer) visible.add((Integer) tag);
                }
                if (moving != null && visible.contains(moving)) {
                    int visFrom = visible.indexOf(moving);
                    int visTo = Math.max(0, Math.min(visible.size() - 1, targetIdx - 2));
                    visible.remove(visFrom);
                    visible.add(visTo, moving);
                    java.util.List<Integer> out = new java.util.ArrayList<>(visible);
                    for (int v : cfgPages()) if (!out.contains(v)) out.add(v);
                    /* 「开始唤醒」是整条流水线的入口：只要它在列表里就必须待在第一位，
                       不能被拖到别的任务后面（要拿掉就走删除，加回来会插回首位） */
                    if (out.contains(0) && out.indexOf(0) != 0) {
                        VdService.logS("编辑任务：不允许把「开始唤醒」拖到其他任务后面（只能删除或新增）→ 本次顺序未保存");
                        toast("「开始唤醒」固定在第一位，只能删除或新增");
                        settleBack();
                        return;
                    }
                    saveCfgPages(out);
                    VdService.logS("编辑任务：松手落点 第 " + visFrom + " 位 → 第 " + visTo + " 位，"
                            + "保存顺序 " + out);
                }
                dragging = false;
                sc.requestDisallowInterceptTouchEvent(false);
                toast("顺序已保存到 " + cfgCurName());
                /* 落下动画：被拖的卡片滑进目标格并缩回原大小，其他卡片同时归位，播完再重建 */
                final int finalOff = (targetIdx - fromIdx) * slot;
                item.animate().cancel();
                item.animate().translationY(finalOff).scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(190)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                        .start();
                try {
                    android.animation.ObjectAnimator.ofFloat(item, "elevation", item.getElevation(), 0f)
                            .setDuration(190).start();
                } catch (Throwable ignored) {}
                for (int i = 0; i < container.getChildCount(); i++) {
                    View c = container.getChildAt(i);
                    if (c == item) continue;
                    c.animate().cancel();
                    c.animate().translationY(0f).setDuration(190)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                            .start();
                }
                wantOff.clear();
                final View dragged = item;
                container.postDelayed(() -> {
                    if (dragged.getParent() == container) {
                        resetCardVisuals(container);
                        rebuildTaskCards();
                    }
                }, 200);
            }

            public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        dy = 0;
                        dragging = false;
                        item = cardAt(downY);
                        if (item == null) return false;
                        sc.requestDisallowInterceptTouchEvent(true);
                        moved = false;
                        VdService.logS("编辑任务：按住分页「" + PAGE_NAMES[(Integer) item.getTag()] + "」");
                        startDrag(item);      /* 手指一按住就拎起来，不等移动 */
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (item == null) return false;
                        if (!moved && Math.abs(e.getRawY() - downY) > dp(6)) moved = true;
                        if (moved) {
                            moveDrag(e.getRawY());
                            autoScroll(e.getRawY());
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        sc.requestDisallowInterceptTouchEvent(false);
                        if (moved && item != null) drop();
                        else { settleBack(); VdService.logS("编辑任务：只是按住松手，未移动，顺序不变"); }
                        item = null;
                        dragging = false;
                        moved = false;
                        return true;
                    case android.view.MotionEvent.ACTION_CANCEL:
                        sc.requestDisallowInterceptTouchEvent(false);
                        if (item != null) settleBack();
                        item = null;
                        dragging = false;
                        moved = false;
                        return true;
                }
                return false;
            }
        });
        VdService.logS("编辑任务：左侧列已接管手势（容器级拖动已就绪）");
    }

    /** 左列上方的功能入口卡（编辑配置 / 编辑任务） */
    private LinearLayout entryCard(String icon, String label) {
        LinearLayout e = new LinearLayout(this);
        e.setOrientation(LinearLayout.HORIZONTAL);
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setPadding(dp(7), dp(8), dp(6), dp(8));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0, 0, 0, dp(4));
        e.setLayoutParams(elp);
        TextView i = new TextView(this);
        i.setText(icon);
        i.setTextSize(15);
        i.setTextColor(C_MAIN_D);
        i.setTypeface(null, Typeface.BOLD);
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
        i.setGravity(Gravity.CENTER);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14.5f);
        t.setTextColor(C_MAIN_D);
        t.setSingleLine(true);
        t.setMaxLines(1);
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(dp(7), 0, 0, 0);
        t.setLayoutParams(tlp);
        e.addView(i);
        e.addView(t);
        return e;
    }

    /** 编辑配置 / 编辑任务期间，其他页面操作一律先拦住，必须先「完成」 */
    private boolean blockWhenEditing() {
        if (editTasks) {
            VdService.logS("操作被忽略：正在编辑任务（其他区域已变暗）");
            toast("正在编辑任务，先点「完成」再开始");
            return true;
        }
        if (cfgMgrOpen) {
            VdService.logS("操作被忽略：正在配置管理（其他区域已变暗）");
            toast("正在配置管理，先关掉再开始");
            return true;
        }
        return false;
    }

    /** 编辑配置 / 编辑任务时，把无关区域整体压暗，视线自然落到编辑面板上 */
    private void applyFocusDim() {
        boolean editing = editTasks || cfgMgrOpen;
        float a = editing ? 0.32f : 1f;
        fadeAlpha(previewBox, a);
        if (mainTabs[0] != null) {
            for (int i = 0; i < mainTabs.length; i++) fadeAlpha(mainTabs[i], a);
        }
        if (tabsLine != null && tabsLine[0] != null) {
            for (int i = 0; i < tabsLine.length; i++) fadeAlpha(tabsLine[i], a);
        }
        fadeAlpha(btnStart, a);
        fadeAlpha(btnQuickOpt, a);
        fadeAlpha(navBarView, a);
        /* 配置管理时左侧分页也压暗；编辑任务时左列是操作区，保持正常亮度 */
        float leftA = cfgMgrOpen ? 0.35f : 1f;
        for (int i = 0; i < PAGE_COUNT; i++) fadeAlpha(subCards[i], leftA);
    }

    private void fadeAlpha(View v, float a) {
        if (v == null) return;
        if (Math.abs(v.getAlpha() - a) < 0.01f) return;
        v.animate().alpha(a).setDuration(180).start();
    }

    /** 两个编辑入口互斥：编辑任务时锁「编辑配置」，配置管理时锁「编辑任务」 */
    private void paintEntryLocks() {
        if (cfgEntryCard != null && cfgEntryCard.getChildCount() > 1) {
            boolean lock = editTasks;
            ((TextView) cfgEntryCard.getChildAt(1)).setTextColor(lock ? Theme.c(0xFFBCAEB4) : C_MAIN_D);
            cfgEntryCard.setAlpha(lock ? 0.5f : 1f);
        }
        if (taskEditCard != null && taskEditCard.getChildCount() > 1) {
            boolean lock = !editTasks && cfgMgrOpen;
            ((TextView) taskEditCard.getChildAt(1)).setTextColor(lock ? Theme.c(0xFFBCAEB4) : C_MAIN_D);
            taskEditCard.setAlpha(lock ? 0.5f : 1f);
        }
    }

    /** 右侧「编辑任务」面板：当前分页列表 + 新增 + 完成 */
    private LinearLayout buildEditTaskPanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText("编辑任务");
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TITLE);
        p.addView(t);

        /* 第二行：只放「完成编辑」，靠右，和配置管理的「完成配置」同一位置 */
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.setMargins(0, dp(8), 0, dp(8));
        btnRow.setLayoutParams(brlp);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        btnRow.addView(spacer);
        TextView doneTop = new TextView(this);
        doneTop.setText("完成编辑");
        doneTop.setTextSize(13);
        doneTop.setTextColor(C_MAIN_D);
        doneTop.setGravity(Gravity.CENTER);
        GradientDrawable dtg = new GradientDrawable();
        dtg.setColor(Theme.c(0xFFFBEEF2));
        dtg.setCornerRadius(dp(12));
        dtg.setStroke(dp(1), Theme.c(0xFFF0DCE3));
        doneTop.setBackground(dtg);
        doneTop.setPadding(dp(14), 0, dp(14), 0);
        doneTop.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)));
        doneTop.setOnClickListener(v -> {
            editTasks = false;
            VdService.logS("编辑任务：点「完成编辑」退出编辑模式");
            toast("已完成任务编辑");
            refreshTaskPage();
        });
        btnRow.addView(doneTop);
        p.addView(btnRow);

        TextView note = new TextView(this);
        note.setText("左侧卡片只能拖动排序，不能删除；新增和删除都在这一栏里操作。"
                + "改动只影响当前这份配置，别的配置不受影响。");
        note.setTextSize(12);
        note.setTextColor(Theme.c(0xFF8A8189));
        note.setPadding(0, dp(6), 0, dp(10));
        p.addView(note);

        TextView h = new TextView(this);
        h.setText("当前分页（数字为顺序）");
        h.setTextSize(12);
        h.setTextColor(Theme.c(0xFF8A8189));
        h.setPadding(0, 0, 0, dp(6));
        p.addView(h);

        editTaskList = new LinearLayout(this);
        editTaskList.setOrientation(LinearLayout.VERTICAL);
        p.addView(editTaskList);

        return p;
    }

    /** 右侧清单里的一行：序号 + 页名 + 删除 */
    private LinearLayout makeTaskRow(final int idx, int order) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(6), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Theme.c(0xFFFFFFFF));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        row.setBackground(bg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, 0, 0, dp(6));
        row.setLayoutParams(rlp);
        row.setTag(Integer.valueOf(idx));

        TextView n = new TextView(this);
        n.setText((order + 1) + ".  " + PAGE_NAMES[idx]);
        n.setTextSize(13);
        n.setTextColor(idx == curSub ? C_MAIN_D : Theme.c(0xFF3A373B));
        n.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView del = cfgIcon("\u2715", Theme.c(0xFFB0505C));
        del.setOnClickListener(v -> fadeOutAndDelete(idx, row));
        row.addView(n);
        row.addView(del);
        return row;
    }

    /** 点 ✕：这一行先淡出滑走，播完再真正删掉（删完不整块重画，不闪） */
    private void fadeOutAndDelete(final int idx, final View row) {
        if (row == null) { deleteTaskPage(idx); return; }
        row.animate().alpha(0f).translationX(dp(26)).setDuration(140)
                .withEndAction(() -> deleteTaskPage(idx)).start();
    }

    /** 重画右侧「编辑任务」里的分页清单与可加回来的模块；animIdx>=0 时让那一行淡入滑下 */
    private void rebuildEditTaskPanel() { rebuildEditTaskPanel(-1); }

    private void rebuildEditTaskPanel(int animIdx) {
        if (editTaskList == null) return;
        int keepY = rightScroll != null ? rightScroll.getScrollY() : 0;
        editTaskList.removeAllViews();
        java.util.List<Integer> pages = cfgPages();
        LinearLayout animRow = null;
        for (int i = 0; i < pages.size(); i++) {
            LinearLayout row = makeTaskRow(pages.get(i), i);
            editTaskList.addView(row);
            if (pages.get(i) == animIdx) animRow = row;
        }

        java.util.List<Integer> rest = new java.util.ArrayList<>();
        for (int i = 0; i < PAGE_COUNT; i++) if (!pages.contains(i) && !pageGone(i)) rest.add(i);
        if (!rest.isEmpty()) {
            TextView h = new TextView(this);
            h.setText("未加入的模块（点一下加回来）");
            h.setTextSize(12);
            h.setTextColor(Theme.c(0xFF8A8189));
            h.setPadding(0, dp(10), 0, dp(6));
            editTaskList.addView(h);
            for (final int idx : rest) {
                TextView chip = new TextView(this);
                chip.setText("＋ " + PAGE_NAMES[idx]);
                chip.setTextSize(13);
                chip.setTextColor(C_MAIN_D);
                chip.setGravity(Gravity.CENTER);
                GradientDrawable cg = new GradientDrawable();
                cg.setColor(Theme.c(0xFFFBEEF2));
                cg.setCornerRadius(dp(11));
                cg.setStroke(dp(1), Theme.c(0xFFF0DCE3));
                chip.setBackground(cg);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
                clp.setMargins(0, 0, 0, dp(6));
                chip.setLayoutParams(clp);
                chip.setOnClickListener(v -> addPageAt(idx));
                editTaskList.addView(chip);
            }
        }

        /* 回到原来的滚动位置：连点新增不用再重新往下拉 */
        if (rightScroll != null) {
            final int ky = keepY;
            rightScroll.post(() -> rightScroll.scrollTo(0, ky));
        }
        /* 新加进来的那一行：从下方一点点滑进位置 */
        if (animRow != null) {
            animRow.setAlpha(0f);
            animRow.setTranslationY(dp(14));
            animRow.animate().alpha(1f).translationY(0f).setDuration(190).start();
        }
    }

    /** 右侧「＋ 模块」：加回来，只重画清单并让新行滑入，不整页重建 */
    private void addPageAt(int idx) {
        java.util.List<Integer> ps = cfgPages();
        if (ps.contains(idx)) return;
        if (idx == 0) ps.add(0, Integer.valueOf(0)); else ps.add(idx);
        saveCfgPages(ps);
        curSub = idx;
        VdService.logS("编辑任务：从右侧新增「" + PAGE_NAMES[idx] + "」");
        toast("已新增：" + PAGE_NAMES[idx]);
        rebuildTaskCards(idx);
    }

    /** 右侧切到「编辑任务」：进编辑模式时淡入一次 */
    private void showEditTaskPanel() {
        if (panelEditTask == null) return;
        boolean wasShown = panelEditTask.getVisibility() == View.VISIBLE;
        showEditTaskPanelNoFade(-1);
        if (!wasShown) {
            panelEditTask.setAlpha(0f);
            panelEditTask.animate().alpha(1f).setDuration(160).start();
        }
    }

    /** 增删分页之后重建清单：不淡入整块面板（那一淡就是用户看到的“闪”），只让新行自己滑进来 */
    private void showEditTaskPanelNoFade(int animIdx) {
        if (panelEditTask == null) return;
        for (int i = 0; i < PAGE_COUNT; i++) if (subPanel[i] != null) subPanel[i].setVisibility(View.GONE);
        if (panelCfgMgr != null) panelCfgMgr.setVisibility(View.GONE);
        panelEditTask.setAlpha(1f);
        rebuildEditTaskPanel(animIdx);
        panelEditTask.setVisibility(View.VISIBLE);
    }

    /** 删除一个任务分页（只影响当前配置） */
    private void deleteTaskPage(int idx) {
        java.util.List<Integer> pages = cfgPages();
        if (pages.size() <= 1) { toast("至少要留一个任务分页"); return; }
        pages.remove(Integer.valueOf(idx));
        saveCfgPages(pages);
        VdService.logS("编辑任务：删除「" + PAGE_NAMES[idx] + "」，只影响配置「" + cfgCurName() + "」");
        if (curSub == idx) curSub = pages.get(0);
        rebuildTaskCards();
        toast("已删除分页：" + PAGE_NAMES[idx]);
    }

    /** 从现有任务模块里挑一个加回来 */
    private void addTaskPage() {
        final java.util.List<Integer> pages = cfgPages();
        final java.util.List<Integer> rest = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (int i = 0; i < PAGE_COUNT; i++) {
            if (!pages.contains(i) && !pageGone(i)) { rest.add(i); labels.add(PAGE_NAMES[i]); }
        }
        if (rest.isEmpty()) { toast(PAGE_COUNT + " 个任务分页都已在列表里"); return; }
        new AlertDialog.Builder(this)
                .setTitle("新增任务分页")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    int idx = rest.get(which);
                    if (idx == 0) pages.add(0, Integer.valueOf(0)); else pages.add(idx);
                    saveCfgPages(pages);
                    curSub = idx;
                    VdService.logS("编辑任务：新增「" + PAGE_NAMES[idx] + "」到配置「" + cfgCurName() + "」");
                    rebuildTaskCards();
                    toast("已新增：" + PAGE_NAMES[idx]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 一键挂机：左列副分页 + 右侧参数 */
    private View pageHangup() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);

        /* 左列：任务分页（顺序与页数按当前配置保存，可在「编辑任务」里增删拖动） */
        ScrollView leftScroll = new ScrollView(this);
        leftScroll.setVerticalScrollBarEnabled(false);
        leftScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams lsp = new LinearLayout.LayoutParams(dp(104),
                LinearLayout.LayoutParams.MATCH_PARENT);
        lsp.setMargins(0, 0, dp(8), 0);
        leftScroll.setLayoutParams(lsp);

        final LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);          /* 拖动时卡片要能浮在其他卡片上面 */
        left.setClipToPadding(false);
        leftScroll.setClipChildren(false);
        left.setLayoutParams(new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        /* 第 1 项：编辑配置（进配置管理） */
        LinearLayout entry = entryCard("\u2630", "编辑配置");
        entry.setOnClickListener(v -> {
            if (editTasks) {
                toast("正在编辑任务，请先点「完成编辑」");
                VdService.logS("编辑配置：被拦截（正在编辑任务）");
                return;
            }
            showCfgMgr();
        });
        cfgEntryCard = entry;
        cfgEntryText = (TextView) entry.getChildAt(1);
        left.addView(entry);

        /* 第 2 项：编辑任务（左侧进入拖动模式；增删分页在右侧） */
        LinearLayout entry2 = entryCard("\u270E", "编辑任务");   /* 左边固定是「编辑任务」，结束编辑在右边 */
        entry2.setOnClickListener(v -> {
            if (!editTasks && cfgMgrOpen) {
                toast("正在编辑配置，请先点右上角「完成配置」");
                VdService.logS("编辑任务：被拦截（正在编辑配置）");
                return;
            }
            if (editTasks) {           /* 已经在编辑：结束入口统一放在右侧参数页 */
                toast("点右侧「完成编辑」结束");
                VdService.logS("编辑任务：请点右侧「完成编辑」按钮结束");
                return;
            }
            editTasks = true;
            VdService.logS(editTasks ? "编辑任务：进入编辑模式（左侧只可拖动排序，增删在右侧参数栏）"
                    : "编辑任务：退出编辑模式，顺序与增删已保存");
            toast(editTasks ? "编辑模式：左侧拖动排序，右侧增删分页" : "已完成任务编辑");
            refreshTaskPage();
        });
        taskEditCard = entry2;
        if (editTasks) {
            GradientDrawable eg = new GradientDrawable();
            eg.setCornerRadius(dp(12));
            eg.setColor(Theme.c(0xFFF7E3E9));
            entry2.setBackground(eg);
        }
        left.addView(entry2);
        paintEntryLocks();

        /* 左列分页卡片：按当前配置的顺序与页数生成 */
        taskLeftBox = left;
        taskLeftScroll = leftScroll;
        buildSubCards(left);

        if (editTasks) attachDragContainer(leftScroll, left);
        leftScroll.addView(left);
        outer.addView(leftScroll);

        /* 右侧参数 */
        rightScroll = new ScrollView(this);
        ScrollView sv = rightScroll;
        sv.setBackgroundColor(C_CARD);
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(C_CARD);
        cg.setCornerRadius(dp(14));
        sv.setBackground(cg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        sv.setLayoutParams(slp);

        panelHolder = new LinearLayout(this);
        panelHolder.setOrientation(LinearLayout.VERTICAL);
        panelHolder.setPadding(dp(14), dp(12), dp(14), dp(12));
        sv.addView(panelHolder);

        panelCfgMgr = buildCfgMgrPanel();
        panelCfgMgr.setVisibility(View.GONE);
        panelHolder.addView(panelCfgMgr);

        /* 编辑任务：右侧整页变成「编辑任务」，新增按钮在这里，不用滚到左列底部 */
        panelEditTask = buildEditTaskPanel();
        panelEditTask.setVisibility(View.GONE);
        panelHolder.addView(panelEditTask);

        for (int i = 0; i < PAGE_COUNT; i++) {
            LinearLayout p = subPage(i);
            p.setVisibility(View.GONE);
            subPanel[i] = p;
            panelHolder.addView(p);
        }
        outer.addView(sv);
        switchSub(curSub);   /* 不要把分页写死成「刷图」，重建时会污染当前选中页 */
        return outer;
    }

    /** 参数卡右上角的小按钮样式 */
    private TextView cfgBtn(String text) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(12);
        b.setTextColor(C_MAIN_D);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.c(0xFFFBEEF2));
        g.setCornerRadius(dp(9));
        g.setStroke(dp(1), Theme.c(0xFFF0DCE3));
        b.setBackground(g);
        return b;
    }

    /* ======================= 配置管理 ======================= */

    /** 任务页各分页的名字，顺序即分页序号 0~7 */
    private static final String[] PAGE_NAMES = {"开始唤醒", "部队出阵", "限时活动", "战场演练",
            "远征内番", "报酬领取", "实时状态", "一振刷花", "习合搓糖"};

    /** 模块身份（代号）：存盘只存这串字，不存「排第几」。
        以后要加新模块，无论插在哪一格，都往这串表里加代号、老代号一个不动，
        老配置里的顺序和勾选就永远不会指到别的页上。下标只当运行时数组位置。 */
    private static final String[] PAGE_ID = {"wake", "sortie", "event", "drill", "expedition",
            "reward", "realtime", "flower", "gou"};

    static int pageIdxOf(String id) {
        if (id == null) return -1;
        for (int i = 0; i < PAGE_ID.length; i++) if (PAGE_ID[i].equals(id)) return i;
        return -1;
    }

    static String pageIdOf(int idx) {
        return (idx >= 0 && idx < PAGE_ID.length) ? PAGE_ID[idx] : null;
    }

    /** 已经并进别处、不再作为任务模块单列的页（代号留在表里保证索引不变）：
        实时状态 → 并入顶部「本丸内務 · 状况」页，读取能力保留给它自己那颗刷新用 */
    static boolean pageGone(int idx) {
        return idx == 6;
    }

    /** 每页的勾选键：开始唤醒沿用老的 wake_on，其余按代号存 */
    static String chkKey(int idx) {
        if (idx == 0) return "wake_on";
        String id = pageIdOf(idx);
        return id == null ? "chk_unknown" : ("chk_" + id);
    }

    /** 默认分页顺序：一振刷花、习合搓糖紧跟在「报酬领取」后面 */
    private static final int[] DEFAULT_PAGES = {0, 1, 2, 3, 4, 5, 7, 8};

    private static final String CFG_SEP = "\u0001";
    private static final String CFG_ALL_KEYS = "wake_on=1;mode=0;era=0;map=0;team=0;form=0";

    /** 当前选中的配置名 */
    /** 一次性迁移：把「本丸资产」这一页从所有配置里摘掉，并把后面两页的编号前移一格 */
    private void migratePagesV2(SharedPreferences sp) {
        if (sp.getBoolean("mig_pages_v2", false)) return;
        SharedPreferences.Editor e = sp.edit();
        for (java.util.Map.Entry<String, ?> en : sp.getAll().entrySet()) {
            String k = en.getKey();
            if (!(k.startsWith("pages_") || k.startsWith("order_"))) continue;
            if (!(en.getValue() instanceof String)) continue;
            String raw = (String) en.getValue();
            if (raw == null || raw.trim().isEmpty()) continue;
            /* 已经是模块代号（wake/sortie…）的不再动，免得同一份数据被搬两遍 */
            if (!raw.matches("[\\s\\d,]*")) continue;
            StringBuilder sb = new StringBuilder();
            boolean changed = false;
            for (String x : raw.split(",")) {
                try {
                    int v = Integer.parseInt(x.trim());
                    if (v == 7) { changed = true; continue; }
                    int nv = v == 8 ? 7 : (v == 9 ? 8 : v);
                    if (nv != v) changed = true;
                    if (sb.length() > 0) sb.append(',');
                    sb.append(nv);
                } catch (Throwable ignored) {}
            }
            if (changed) e.putString(k, sb.toString());
        }
        /* 勾选键也按页序号存，刷花/搓糖前移一格：旧 chk_8=刷花 → chk_7，旧 chk_9=搓糖 → chk_8 */
        boolean b7 = sp.getBoolean("chk_7", false), b8 = sp.getBoolean("chk_8", false), b9 = sp.getBoolean("chk_9", false);
        e.putBoolean("chk_7", b8);
        e.putBoolean("chk_8", b9);
        e.remove("chk_9");
        if (b7) VdService.logS("任务分页迁移：旧的 chk_7（本丸资产）不是可勾项，已丢弃");
        e.putBoolean("mig_pages_v2", true).apply();
        VdService.logS("任务分页迁移：本丸资产已并进顶部「本丸内務」，各配置已同步更新编号");
    }

    /** 一次性迁移（代号化）：页序从「排第几」改成模块代号，勾选键 chk_N 改成 chk_<代号>。
     *  动之前先把老值原样备份到 bak_ 开头的键，出问题能照原样还原。 */
    private void migratePagesV3(SharedPreferences sp) {
        if (sp.getBoolean("mig_pages_v3", false)) return;
        SharedPreferences.Editor e = sp.edit();
        java.util.Map<String, ?> all = sp.getAll();
        int pageKeys = 0, chkKeys = 0;
        for (java.util.Map.Entry<String, ?> en : all.entrySet()) {
            String k = en.getKey();
            if (!(en.getValue() instanceof String)) continue;
            if (!(k.startsWith("pages_") || k.startsWith("order_"))) continue;
            String raw = (String) en.getValue();
            if (raw == null || raw.trim().isEmpty()) continue;
            StringBuilder sb = new StringBuilder();
            boolean changed = false;
            for (String x : raw.split(",")) {
                String t = x.trim();
                if (t.isEmpty()) continue;
                int v = -1;
                if (t.matches("\\d+")) {
                    try { v = Integer.parseInt(t); } catch (Throwable ignored) {}
                    if (v < 0 || v >= PAGE_ID.length) v = -1;
                    changed = true;
                } else {
                    v = pageIdxOf(t);
                }
                if (v < 0) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(PAGE_ID[v]);
            }
            if (!changed || sb.length() == 0) continue;
            e.putString("bak_" + k, raw);
            String fin = sb.toString();
            /* 老配置是在「一振刷花 / 习合搓糖」之前存的：这一次把它们补到「报酬领取」后面，
               补完就记成用户自己的顺序，以后删掉不会再自己长回来 */
            if (k.startsWith("pages_")) {
                java.util.List<String> ids = new java.util.ArrayList<>();
                for (String t : fin.split(",")) if (!t.isEmpty()) ids.add(t);
                int at = ids.indexOf("reward");
                if (!ids.contains("flower")) ids.add(at >= 0 ? at + 1 : ids.size(), "flower");
                int at9 = ids.indexOf("flower");
                if (!ids.contains("gou")) ids.add(at9 >= 0 ? at9 + 1 : ids.size(), "gou");
                StringBuilder f2 = new StringBuilder();
                for (String t : ids) { if (f2.length() > 0) f2.append(','); f2.append(t); }
                fin = f2.toString();
            }
            e.putString(k, fin);
            pageKeys++;
        }
        for (int i = 1; i < PAGE_ID.length; i++) {
            String oldK = "chk_" + i, newK = chkKey(i);
            if (!sp.contains(oldK)) continue;
            boolean v = sp.getBoolean(oldK, false);
            e.putBoolean("bak_" + oldK, v);
            e.putBoolean(newK, v);
            chkKeys++;
        }
        for (int i = 1; i < PAGE_ID.length; i++) e.remove("chk_" + i);
        e.putBoolean("mig_pages_v3", true).apply();
        VdService.logS("任务分页代号化：顺序 " + pageKeys + " 份、" + chkKeys + " 个勾选已搬到模块代号上（老值备份在 bak_ 键）");
    }

    private String cfgCurName() {
        java.util.List<String> ns = cfgNames();
        int cur = getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0);
        return ns.get(Math.max(0, Math.min(ns.size() - 1, cur)));
    }

    /** 任务分页存储键：每个配置各存一份（顺序 + 有哪些页） */
    private String cfgPagesKey() {
        return "pages_" + getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0);
    }

    /** 当前配置的任务分页（有顺序、可增删） */
    private java.util.List<Integer> cfgPages() {
        android.content.SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        String raw = sp.getString(cfgPagesKey(), "");
        if (raw == null || raw.trim().isEmpty()) raw = sp.getString("order_" + sp.getInt("cfg_cur", 0), "");
        java.util.List<Integer> out = new java.util.ArrayList<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String x : raw.split(",")) {
                String t = x.trim();
                if (t.isEmpty()) continue;
                int v = -1;
                if (t.matches("\\d+")) {
                    try { v = Integer.parseInt(t); } catch (Throwable ignored) {}
                    if (v < 0 || v >= PAGE_ID.length) v = -1;
                } else {
                    v = pageIdxOf(t);
                }
                if (v >= 0 && !pageGone(v) && !out.contains(v)) out.add(v);
            }
        }
        /* 只有「这份配置还从来没存过顺序」时才给默认那一套；
           存过就按用户自己排的来——删掉的页不许自己长回来 */
        if (out.isEmpty()) for (int v : DEFAULT_PAGES) out.add(v);
        return out;
    }

    private void saveCfgPages(java.util.List<Integer> pages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pageIdOf(pages.get(i)));
        }
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putString(cfgPagesKey(), sb.toString()).apply();
        VdService.logS("任务分页已保存到「" + cfgCurName() + "」：" + sb
                + "（共 " + pages.size() + " 页）");
    }

    /** 拖动结束：按左列当前真实顺序写回 */
    private void saveCfgOrder(android.view.ViewGroup container) {
        java.util.List<Integer> pages = new java.util.ArrayList<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            Object tag = container.getChildAt(i).getTag();
            if (tag instanceof Integer) pages.add((Integer) tag);
        }
        if (!pages.isEmpty()) saveCfgPages(pages);
        /* 拖动只是换顺序：卡片已经在位，只把右侧清单同步一下，不重画左列 */
        if (editTasks) rebuildEditTaskPanel();
    }

    /** 参数一改就写回当前配置，做到「热保存」、配置之间互不干扰 */
    private void hotSaveCfg() {
        try {
            int cur = getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0);
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putString("cfg_data_" + cur, cfgSnapshotNow()).apply();
        } catch (Throwable ignored) {}
    }

    private java.util.List<String> cfgNames() {
        String raw = getSharedPreferences(PREF, MODE_PRIVATE).getString("cfg_names", "配置-1");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String x : raw.split(CFG_SEP)) if (!x.trim().isEmpty()) out.add(x);
        if (out.isEmpty()) out.add("配置-1");
        return out;
    }

    private void cfgSaveNames(java.util.List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(CFG_SEP);
            sb.append(names.get(i));
        }
        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString("cfg_names", sb.toString()).apply();
    }

    /** 每份配置要热保存的所有参数：键 / 类型 / 默认值。
     *  分页勾选 + 唤醒页 + 出阵页 + 限时活动页，各页各存各的，互不覆盖。 */
    private static final String[] CFG_SPEC = {
            /* 分页勾选（按模块代号存，不按排第几；wake 用 wake_on 那一条） */
            "chk_sortie:b:false", "chk_event:b:false", "chk_drill:b:false", "chk_expedition:b:false",
            "chk_reward:b:false", "chk_realtime:b:false", "chk_flower:b:false", "chk_gou:b:false",
            /* 开始唤醒 */
            "wake_on:b:true", "wake_mode:i:1", "wake_timeout:i:0", "q_mute_launch:b:false",
            /* 部队出阵 */
            "mode:i:0", "era:i:0", "era_ikyo:i:0", "map:i:0", "map_ikyo:i:0", "team:i:0",
            "rep_on:b:false", "rep_ticket:b:false", "rep_count:f:1", "rep_states:i:4",
            "battle_points:f:20", "round_rest:f:1", "loop_times:f:2",
            "kasou_policy:i:0", "form:i:0", "tap_auto:b:true", "tap_gap:f:0.5",
            "chg_cap:b:true", "chg_every:f:1",
            /* 限时活动：活动选择是共用的，各活动的参数各自一套（催物連隊戦 = ev0_*） */
            "ev_kind:i:0", "ev0_diff:i:3", "ev0_team:i:0", "ev0_chg_cap:b:true", "ev0_chg_every:f:1",
            "ev0_kasou:i:1", "ev0_rest:f:1", "ev0_loop:f:2", "ev0_ticket_on:b:false", "ev0_ticket_num:f:99"
    };

    /** 当前所有参数的快照串（按 CFG_SPEC 逐项记下类型正确的值） */
    private String cfgSnapshotNow() {
        android.content.SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        StringBuilder sb = new StringBuilder();
        for (String spec : CFG_SPEC) {
            String[] t = spec.split(":");
            String k = t[0];
            /* 一律走 Pilot 的容错读取：界面数值按 float 存、有些键历史上存过 int，
               直接 getInt 会抛 ClassCastException，把整份配置的快照搞坏 */
            if (t[1].equals("b")) sb.append(k).append('=').append(Pilot.gb(sp, k, t[2].equals("true")));
            else if (t[1].equals("i")) sb.append(k).append('=').append(Pilot.gi(sp, k, Integer.parseInt(t[2])));
            else sb.append(k).append('=').append(Pilot.gf(sp, k, Float.parseFloat(t[2])));
            sb.append(';');
        }
        return sb.toString();
    }

    /** 全新配置的默认快照：各页参数回到各自的默认值 */
    private String cfgSnapshotDefault() {
        StringBuilder sb = new StringBuilder();
        for (String spec : CFG_SPEC) {
            String[] t = spec.split(":");
            sb.append(t[0]).append('=').append(t[2]).append(';');
        }
        return sb.toString();
    }

    private void cfgApply(String snap) {
        android.content.SharedPreferences.Editor e = getSharedPreferences(PREF, MODE_PRIVATE).edit();
        try {
            java.util.HashMap<String, String> map = new java.util.HashMap<>();
            for (String seg : snap.split(";")) {
                int i = seg.indexOf('=');
                if (i <= 0) continue;
                String k = seg.substring(0, i).trim(), v = seg.substring(i + 1).trim();
                if (!k.isEmpty() && !v.isEmpty()) map.put(k, v);
            }
            /* 老快照里勾选是按「排第几」存的（chk_1…chk_8）：能对上代号的搬过来，别丢勾选 */
            for (int i = 1; i < PAGE_ID.length; i++) {
                String nk = chkKey(i), ok = "chk_" + i;
                if (!map.containsKey(nk) && map.containsKey(ok)) map.put(nk, map.get(ok));
            }
            /* 快照里没有的键（老配置、或后来新加的参数）一律按默认值落回去，
               这样每份配置、每一页的参数都各归各的，不会被上一份残留污染 */
            for (String spec : CFG_SPEC) {
                String[] t = spec.split(":");
                String k = t[0];
                String v = map.containsKey(k) ? map.get(k) : t[2];
                if (t[1].equals("b")) e.putBoolean(k, v.equals("true"));
                else if (t[1].equals("i")) e.putInt(k, Integer.parseInt(v));
                else e.putFloat(k, Float.parseFloat(v));
            }
            e.apply();
            Pilot.ERA = getSharedPreferences(PREF, MODE_PRIVATE).getInt("era", 0);
            Pilot.MAP = getSharedPreferences(PREF, MODE_PRIVATE).getInt("map", 0);
        } catch (Throwable ignored) {}
    }

    private LinearLayout buildCfgMgrPanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("配置管理");
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TITLE);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        p.addView(titleRow);           /* 第一行：只有「配置管理」标题 */

        /* 第二行：新建配置 + 完成，靠右并排 */
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.setMargins(0, dp(8), 0, dp(8));
        btnRow.setLayoutParams(brlp);

        TextView add = cfgBtn("新建配置");
        add.setTextSize(13);
        add.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)));
        add.setOnClickListener(v -> {
            /* 先把当前配置的最新状态存好，保证新建不影响已有配置 */
            hotSaveCfg();
            String oldName = cfgCurName();
            String oldSnap = getSharedPreferences(PREF, MODE_PRIVATE)
                    .getString("cfg_data_" + getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0), "");
            java.util.List<String> names = cfgNames();
            names.add("配置-" + (names.size() + 1));
            cfgSaveNames(names);
            final int newIdx = names.size() - 1;
            String def = cfgSnapshotDefault();
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putString("cfg_data_" + newIdx, def)
                    .remove("order_" + newIdx)      /* 新配置的排序回到默认顺序 */
                    .remove("pages_" + newIdx)      /* 新配置含全部 8 个分页 */
                    .putInt("cfg_cur", newIdx).apply();
            cfgApply(def);
            curSub = 0;   /* 新配置默认停在「唤醒」分页 */
            VdService.logS("新建配置：" + names.get(newIdx)
                    + "（分页全不勾、参数为初始值）");
            VdService.logS("新建配置 · 旧配置「" + oldName + "」快照保持不变：" + oldSnap);
            VdService.logS("新建配置 · 配置-1.." + newIdx + " 的勾选与参数各自独立存储，互不覆盖");
            rebuildTaskCards();    /* 只重建左列分页卡片，不整页重画（配置面板它自己会摆好） */
            if (!cfgMgrOpen) showCfgMgr();
        });
        TextView done = cfgBtn("完成配置");
        done.setTextSize(13);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        dlp.setMargins(dp(8), 0, 0, 0);
        done.setLayoutParams(dlp);
        done.setOnClickListener(v -> {
            java.util.List<Integer> ps = cfgPages();
            int back = ps.contains(curSub) ? curSub : ps.get(0);
            VdService.logS("配置管理：点「完成配置」退出，回到分页「" + PAGE_NAMES[back] + "」");
            switchSub(back);
        });

        titleRow.addView(t);
        btnRow.addView(add);                       /* 新建配置：靠左 */
        View spacer = new View(this);              /* 中间弹开，把「完成配置」顶到右边 */
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        btnRow.addView(spacer);
        btnRow.addView(done);                      /* 完成配置：靠右 */
        p.addView(btnRow);

        cfgListBox = new LinearLayout(this);
        cfgListBox.setOrientation(LinearLayout.VERTICAL);
        cfgListBox.setPadding(0, dp(10), 0, 0);
        p.addView(cfgListBox);
        return p;
    }

    private void rebuildCfgList() {
        if (cfgListBox == null) return;
        int keepY = rightScroll != null ? rightScroll.getScrollY() : 0;
        cfgListBox.removeAllViews();
        final java.util.List<String> names = cfgNames();
        int cur = getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0);
        if (cur >= names.size()) cur = 0;

        for (int i = 0; i < names.size(); i++) {
            final int idx = i;
            boolean on = i == cur;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(8), dp(10));
            GradientDrawable rg = new GradientDrawable();
            rg.setCornerRadius(dp(12));
            rg.setColor(on ? Theme.c(0xFFF4E1E8) : C_CARD);
            rg.setStroke(dp(1), on ? C_MAIN : Theme.c(0xFFE6DFE1));
            row.setBackground(rg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(8));
            row.setLayoutParams(rlp);
            row.setTag(Integer.valueOf(idx));

            TextView radio = new TextView(this);
            radio.setText(on ? "\u25C9" : "\u25CB");
            radio.setTextSize(15);
            radio.setTextColor(on ? C_MAIN : Theme.c(0xFF9C969A));
            radio.setLayoutParams(new LinearLayout.LayoutParams(dp(24), dp(24)));
            radio.setGravity(Gravity.CENTER);

            TextView name = new TextView(this);
            name.setText(names.get(i));
            name.setTextSize(14);
            name.setTextColor(on ? C_MAIN_D : C_TEXT);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.setMargins(dp(6), 0, 0, 0);
            name.setLayoutParams(nlp);

            TextView edit = cfgIcon("\u270E", C_TEXT);
            TextView copy = cfgIcon("\u29C9", C_TEXT);
            TextView del = cfgIcon("\u2715", Theme.c(0xFFB0505C));
            edit.setOnClickListener(v -> renameCfg(idx));
            copy.setOnClickListener(v -> {
                java.util.List<String> ns = cfgNames();
                ns.add(ns.get(idx) + " 副本");
                cfgSaveNames(ns);
                if (idx == getSharedPreferences(PREF, MODE_PRIVATE).getInt("cfg_cur", 0)) hotSaveCfg();
                String data = getSharedPreferences(PREF, MODE_PRIVATE)
                        .getString("cfg_data_" + idx, cfgSnapshotNow());
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putString("cfg_data_" + (ns.size() - 1), data).apply();
                VdService.logS("复制配置：" + names.get(idx) + " → " + ns.get(ns.size() - 1));
                rebuildCfgList();
            });
            del.setOnClickListener(v -> {
                java.util.List<String> ns = cfgNames();
                if (ns.size() <= 1) { toast("至少保留一个配置"); return; }
                String gone = ns.remove(idx);
                cfgSaveNames(ns);
                android.content.SharedPreferences spD = getSharedPreferences(PREF, MODE_PRIVATE);
                int curD = spD.getInt("cfg_cur", 0);
                android.content.SharedPreferences.Editor eD = spD.edit();
                for (int ddi = idx; ddi < ns.size(); ddi++) {
                    String mv = spD.getString("cfg_data_" + (ddi + 1), null);
                    if (mv != null) eD.putString("cfg_data_" + ddi, mv);
                    else eD.remove("cfg_data_" + ddi);
                }
                eD.remove("cfg_data_" + ns.size());
                for (int ddo = idx; ddo < ns.size(); ddo++) {
                    String mo = spD.getString("order_" + (ddo + 1), null);
                    if (mo != null) eD.putString("order_" + ddo, mo);
                    else eD.remove("order_" + ddo);
                    String mp = spD.getString("pages_" + (ddo + 1), null);
                    if (mp != null) eD.putString("pages_" + ddo, mp);
                    else eD.remove("pages_" + ddo);
                }
                eD.remove("order_" + ns.size());
                eD.remove("pages_" + ns.size());
                int newCur = curD;
                if (curD == idx) newCur = Math.min(idx, ns.size() - 1);
                else if (curD > idx) newCur = curD - 1;
                eD.putInt("cfg_cur", newCur).apply();
                VdService.logS("删除配置：" + gone + "；其余配置数据已前移，当前 = " + cfgCurName());
                if (curD == idx) {
                    String nd = spD.getString("cfg_data_" + newCur, cfgSnapshotDefault());
                    cfgApply(nd);
                    curSub = 0;
                    rebuildTaskCards();
                    if (!cfgMgrOpen) showCfgMgr();
                } else {
                    rebuildCfgList();
                }
            });

            row.addView(radio);
            row.addView(name);
            row.addView(edit);
            row.addView(copy);
            row.addView(del);
            row.setOnClickListener(v -> {
                hotSaveCfg();   /* 切走前先把当前配置存好，互不干扰 */
                getSharedPreferences(PREF, MODE_PRIVATE).edit()
                        .putInt("cfg_cur", idx).apply();
                String data = getSharedPreferences(PREF, MODE_PRIVATE)
                        .getString("cfg_data_" + idx, "");
                if (!data.isEmpty()) cfgApply(data);
                VdService.logS("切换配置：" + names.get(idx)
                        + (data.isEmpty() ? "（没有存参数，按当前界面）" : "，参数已套用，留在当前页"));
                toast("已切换到 " + names.get(idx));
                curSub = 0;
                rebuildTaskCards();
                if (!cfgMgrOpen) showCfgMgr();
            });
            cfgListBox.addView(row);
        }
    }

    private TextView cfgIcon(String glyph, int color) {
        TextView v = new TextView(this);
        v.setText(glyph);
        v.setTextSize(15);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(8), dp(4), dp(8), dp(4));
        return v;
    }

    private void renameCfg(final int idx) {
        final java.util.List<String> names = cfgNames();
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(names.get(idx));
        et.setSelection(et.getText().length());
        new AlertDialog.Builder(this)
                .setTitle("重命名配置")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty()) return;
                    names.set(idx, n);
                    cfgSaveNames(names);
                    VdService.logS("重命名配置：第 " + (idx + 1) + " 个 → " + n);
                    /* 只改这一行的文字，不重画整份清单 —— 重画会闪一下 */
                    if (cfgListBox != null) {
                        for (int i = 0; i < cfgListBox.getChildCount(); i++) {
                            View r0 = cfgListBox.getChildAt(i);
                            if (!(r0.getTag() instanceof Integer) || (Integer) r0.getTag() != idx) continue;
                            if (r0 instanceof LinearLayout) {
                                LinearLayout lr = (LinearLayout) r0;
                                if (lr.getChildCount() > 1 && lr.getChildAt(1) instanceof TextView) {
                                    ((TextView) lr.getChildAt(1)).setText(n);
                                }
                            }
                            break;
                        }
                    }
                })
                .show();
    }

    /** 就地重建任务页（保持当前导航页和分页），避免 recreate 跳回首页 */
    /** 增删 / 排序之后：只重画左列卡片和右侧面板，页面不重建，所以不会闪、也不丢滚动位置 */
    private void rebuildTaskCards() { rebuildTaskCards(-1); }

    private void rebuildTaskCards(int animIdx) {
        if (taskLeftBox == null) { refreshTaskPage(); return; }
        int keepScroll = taskLeftScroll != null ? taskLeftScroll.getScrollY() : 0;
        resetCardVisuals(taskLeftBox);
        int removed = 0;
        while (taskLeftBox.getChildCount() > 2) { taskLeftBox.removeViewAt(2); removed++; }
        for (int i = 0; i < PAGE_COUNT; i++) { subCards[i] = null; subItems[i] = null; subBoxes[i] = null; }
        buildSubCards(taskLeftBox);
        resetCardVisuals(taskLeftBox);
        VdService.logS("编辑任务：局部重建分页卡片（去掉 " + removed + " 张旧的，建成 "
                + (taskLeftBox.getChildCount() - 2) + " 张）");
        if (editTasks) attachDragContainer(taskLeftScroll, taskLeftBox);
        if (taskLeftScroll != null) taskLeftScroll.scrollTo(0, keepScroll);
        java.util.List<Integer> ps = cfgPages();
        if (!ps.contains(curSub)) curSub = ps.get(0);
        /* 不走 switchSub：它会把参数页露出来一帧，右侧就闪一下。
           这里只把选中态和各面板的显隐直接摆好。 */
        for (int i = 0; i < PAGE_COUNT; i++) {
            if (subPanel[i] != null) subPanel[i].setVisibility(View.GONE);
            paintSubItem(i);
        }
        paintEntryLocks();
        if (cfgMgrOpen) {
            if (panelEditTask != null) panelEditTask.setVisibility(View.GONE);
            showCfgMgr();
        } else if (editTasks) {
            showEditTaskPanelNoFade(animIdx);
        }
        applyFocusDim();
        paintStartBtn();
    }

    private void refreshTaskPage() {
        final int keepSub = curSub;   /* 重建过程可能改动 curSub，这里先记下来 */
        try {
            View old = navPages.get(1);
            View parent = (View) old.getParent();
            if (!(parent instanceof android.view.ViewGroup)) {
                VdService.logS("刷新任务页：找不到容器，跳过");
                return;
            }
            android.view.ViewGroup g = (android.view.ViewGroup) parent;
            int index = g.indexOfChild(old);
            boolean visible = old.getVisibility() == View.VISIBLE;
            View fresh = pageTask();
            /* 先把新页贴上去、再摘掉旧页：中间不留空白帧，就不会闪一下 */
            fresh.setVisibility(visible ? View.VISIBLE : View.GONE);
            index = Math.max(0, Math.min(index, g.getChildCount()));
            g.addView(fresh, index, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            g.removeView(old);
            navPages.set(1, fresh);
            switchMain(curMain);
            curSub = keepSub;
            switchSub(keepSub);
            if (editTasks) showEditTaskPanel();   /* 编辑模式：右侧固定是编辑任务页 */
            applyFocusDim();
            paintStartBtn();
            refreshRuntime();
        } catch (Throwable t) {
            VdService.logS("刷新任务页失败：" + t);
        }
    }

    private void showCfgMgr() {
        boolean wasShown = panelCfgMgr != null && panelCfgMgr.getVisibility() == View.VISIBLE;
        int keepY = rightScroll != null ? rightScroll.getScrollY() : 0;
        cfgMgrOpen = true;
        for (int i = 0; i < PAGE_COUNT; i++) subPanel[i].setVisibility(View.GONE);
        if (panelEditTask != null) panelEditTask.setVisibility(View.GONE);
        panelCfgMgr.setVisibility(View.VISIBLE);
        paintEntryLocks();
        applyFocusDim();
        /* 只有第一次进「配置管理」才淡入；之后新建/删除/切换配置都直接显示，
           否则每操作一次面板淡一下，就是那下闪 */
        if (wasShown) {
            panelCfgMgr.setAlpha(1f);
        } else {
            panelCfgMgr.setAlpha(0f);
            panelCfgMgr.animate().alpha(1f).setDuration(160).start();
        }
        if (cfgEntryCard != null) {
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(12));
            g.setColor(Theme.c(0xFFF7E3E9));
            cfgEntryCard.setBackground(g);
        }
        for (int i = 0; i < PAGE_COUNT; i++) paintSubItem(i);
        rebuildCfgList();
        if (rightScroll != null) {
            final int ky = keepY;
            rightScroll.post(() -> rightScroll.scrollTo(0, ky));
        }
    }

    private void switchSub(int idx) {
        curSub = idx;
        cfgMgrOpen = false;
        if (panelCfgMgr != null) panelCfgMgr.setVisibility(View.GONE);
        if (panelEditTask != null) panelEditTask.setVisibility(View.GONE);
        paintEntryLocks();
        if (cfgEntryCard != null) cfgEntryCard.setBackground(null);
        for (int i = 0; i < PAGE_COUNT; i++) {
            subPanel[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            paintSubItem(i);
        }
        applyFocusDim();   /* 退出编辑态时把变暗的区域还原 */
    }

    /** 画左列分页卡片：选中页整张玫粉 + 白字 + 白底玫勾；未选中白底卡片 */
    private void paintSubItem(int i) {
        if (subCards[i] == null || subBoxes[i] == null || subItems[i] == null) return;
        boolean sel = (i == curSub);
        boolean on = subBoxes[i].isSelected();

        GradientDrawable card = new GradientDrawable();
        card.setCornerRadius(dp(14));
        if (sel) {
            card.setColor(C_MAIN);
        } else {
            card.setColor(C_CARD);
            card.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        }
        subCards[i].setBackground(card);

        subItems[i].setTextColor(sel ? Theme.onPrimary() : Theme.c(0xFF3A373B));
        subItems[i].setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);

        GradientDrawable box = new GradientDrawable();
        box.setCornerRadius(dp(5));
        TextView b = subBoxes[i];
        if (sel) {
            box.setColor(Theme.onPrimary());
            b.setTextColor(C_MAIN);
        } else if (on) {
            box.setColor(C_MAIN);
            b.setTextColor(Theme.onPrimary());
        } else {
            box.setColor(0x00000000);
            box.setStroke(dp(2), Theme.c(0xFFD8C8CE));
            b.setTextColor(Theme.onPrimary());
        }
        b.setText(on ? "\u2713" : "");
        b.setBackground(box);
    }

    private LinearLayout subPage(int idx) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        LinearLayout outside = null;   /* 全局开关：运行中也随时能改，不跟着参数一起锁 */

        switch (idx) {
            case 0: buildWakePanel(p);
                    break;
            case 1: buildSortiePanel(p);
                    break;
            case 2: buildEventPanel(p);
                    break;
            case 3: try { buildEnshuPanel(p); } catch (Throwable t) {
                        p.addView(subNote("战场演练参数页没建起来：" + t));
                    }
                    break;
            case 4:
                    p.addView(subNote("派遣远征、安排内番、到点收回与再派。参数（队伍、目的地、时长）等你定。"));
                    {
                        LinearLayout nbCard = subCard();
                        nbCard.addView(settingToggle("内番结束后自动续番", KEY_INNER_KEEP, true,
                                "全局开关：不参与「远征内番」这个任务的流程，所有登录本丸、返回本丸的时候都按这里走。\n"
                                        + "开＝点「はい」，接着用同一批刀续番；关＝点「いいえ」，不续番，刀直接空出来。"));
                        p.addView(nbCard);
                    }
                    break;
            case 5:
                    p.addView(subNote("一键收取：进任务页点「一括受取」。"));
                    {
                        LinearLayout rwCard = subCard();
                        rwCard.addView(settingToggle("日課", "rw_daily", true, ""));
                        rwCard.addView(settingToggle("月課", "rw_month", true, ""));
                        rwCard.addView(settingToggle("主線", "rw_main", false, ""));
                        rwCard.addView(settingToggle("活動", "rw_event", true, ""));
                        p.addView(rwCard);
                    }
                    break;
            case 6: p.addView(Realtime.page(this));
                    break;
            case 7: buildFlowerPanel(p);
                    break;
            case 8:
                    p.addView(subNote("同名刀习合升乱舞，换根兵糖。参数（按刀名挑哪几把、升到乱舞 4 还是 7）等你定。"));
                    break;
            default:
                    break;
        }
        /* 任务参数页（唤醒 / 部队出阵 / 限时活动）：跑起来之后盖一层锁。
           参数是「点开始任务」那一刻读一次的，运行中改了也不会进引擎；
           与其让人以为改了生效，不如直接不让改 —— 点停止后自动解锁。 */
        if (hasParams(idx)) {
            final FrameLayout wrap = new FrameLayout(this);
            wrap.addView(p, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
            TextView veil = new TextView(this);
            veil.setBackgroundColor(Theme.dark ? 0xE6161314 : 0xCCF7F3F5);
            veil.setText("\uD83D\uDD12 任务运行中 · 本页参数已锁定\n\n参数只在点「开始任务」时读一次\n跑起来再改不会生效\n\n要改参数：先点下方「停止任务」");
            veil.setTextSize(13);
            veil.setTextColor(Theme.c(0xFF8A6E76));
            /* 说明贴着参数页开头摆，别飘在整页正中 */
            veil.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            veil.setPadding(dp(16), dp(9), dp(16), 0);
            veil.setLineSpacing(dp(3), 1f);
            veil.setClickable(true);
            veil.setOnClickListener(v -> toast("任务运行中，参数已锁定：先点「停止任务」再改"));
            veil.setVisibility(View.GONE);
            wrap.addView(veil, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            lockVeils.add(veil);
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(wrap);
            if (outside != null) box.addView(outside);
            return box;
        }
        return p;
    }

    /* ==================== 战场演练参数页 ==================== */

    /** 战场演练：演练场对局，选对手打完回本丸。参数页口径已定稿 */
    private void buildEnshuPanel(LinearLayout p) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        /* 本页四个参数的默认值先落盘，保证「页面上显示多少、模块就跑多少」 */
        if (!sp.contains("ens_cnt")) sp.edit().putInt("ens_cnt", 1).apply();
        if (!sp.contains("ens_team")) sp.edit().putInt("ens_team", 0).apply();
        if (!sp.contains("ens_chg_cap")) sp.edit().putBoolean("ens_chg_cap", true).apply();
        /* 「每刷几次演练换一次」这一行是小数型输入行，必须按浮点存；0.764 曾按整数存过，这里顺手纠正 */
        if (!sp.contains("ens_chg_every")) sp.edit().putFloat("ens_chg_every", 1f).apply();
        else if (sp.getAll().get("ens_chg_every") instanceof Integer) {
            sp.edit().putFloat("ens_chg_every", ((Integer) sp.getAll().get("ens_chg_every")).floatValue()).apply();
        }

        /* 卡：演练次数（自己填，只收 1–5 的整数，框里不带单位） */
        LinearLayout cCnt = subCard();
        cCnt.addView(cardTitle("演练次数"));
        cCnt.addView(numRowUnit("打几场", "ens_cnt", 1, 1, 5, ""));
        p.addView(cCnt);

        /* 卡：选择部队（1–5，五格单选） */
        LinearLayout cTeam = subCard();
        cTeam.addView(cardTitle("选择部队"));
        final String[] teams = {"一", "二", "三", "四", "五"};
        cTeam.addView(chipGrid(teams, 5, Math.max(0, Math.min(4, sp.getInt("ens_team", 0))),
                i -> {
                    sp.edit().putInt("ens_team", i).apply();
                    VdService.logS("战场演练 · 选择部队 = 部队" + teams[i]);
                }));
        p.addView(cTeam);

        /* 卡：自动更换队长（与部队出阵那张同款，量程按演练收到 1–5） */
        LinearLayout cCap = subCard();
        cCap.addView(cardTitle("自动更换队长"));
        cCap.addView(settingToggle("开启自动更换", "ens_chg_cap", true,
                "到部隊選択界面时，把気力最低（最累）的那把刀换到队长位"));
        cCap.addView(numRowInlineBare("每刷几次演练换一次", "ens_chg_every", 1, 1, 5, true));
        p.addView(cCap);
    }

    /* ==================== 一振刷花参数页 ==================== */

    /** 一振刷花：1-1 反复出阵，把気力刷到阈值。界面口径已定稿，流程（换刀/装刀装）待设计 */
    private void buildFlowerPanel(LinearLayout p) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        p.addView(subNote("只带一振刀出阵 1-1，将気力值刷到设定值为止。"));

        /* 卡：选择部队 */
        LinearLayout cTeam = subCard();
        cTeam.addView(cardTitle("选择部队"));
        LinearLayout tr = new LinearLayout(this);
        tr.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] teamB = new TextView[5];
        String[] teamNames = {"一", "二", "三", "四", "五"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView b = chip(teamNames[i]);
            b.setOnClickListener(v -> {
                for (int k = 0; k < 5; k++) paintChipBtn(teamB[k], k == idx);
                sp.edit().putInt("flo_team", idx).apply();
            });
            teamB[i] = b;
            tr.addView(b);
        }
        int curTeam = Math.max(0, Math.min(4, sp.getInt("flo_team", 0)));
        for (int k = 0; k < 5; k++) paintChipBtn(teamB[k], k == curTeam);
        cTeam.addView(tr);
        p.addView(cTeam);

        /* 卡：刀装状态（两项都可勾，全勾=不筛选） */
        LinearLayout cEq = subCard();
        cEq.addView(cardTitle("刀装状态", "（可多选）"));
        cEq.addView(pillGroup(new String[]{"未装备", "已装备"},
                new String[]{"flo_eq_une", "flo_eq_equip"}, true, 2));
        p.addView(cEq);

        /* 卡：极化状态 */
        LinearLayout cPol = subCard();
        cPol.addView(cardTitle("极化状态", "（可多选）"));
        cPol.addView(pillGroup(new String[]{"初始刀", "极化刀"},
                new String[]{"flo_pol_init", "flo_pol_kai"}, true, 2));
        p.addView(cPol);

        /* 卡：刀剑种类（刀种，多选；全勾=不筛选） */
        LinearLayout cType = subCard();
        cType.addView(cardTitle("刀剑种类", "（可多选）"));
        cType.addView(pillRows(
                new String[]{"短刀", "脇差", "打刀", "太刀", "大太刀", "槍", "薙刀", "剣"},
                new String[]{"flo_tp0", "flo_tp1", "flo_tp2", "flo_tp3",
                        "flo_tp4", "flo_tp5", "flo_tp6", "flo_tp7"}, true, 3));
        p.addView(cType);

        /* 卡：刷几把刀（1–100，不能填 0，没有「全刷完」） */
        LinearLayout cCount = subCard();
        cCount.addView(numRowUnit("刷几把刀", "flo_count", 12, 1, 100, ""));
        cCount.addView(cardNote("填几就刷几把，1–100"));
        p.addView(cCount);

        /* 卡：刀剑等级（大于 / 大于等于 自选，1–199） */
        LinearLayout cLv = subCard();
        cLv.addView(cmpRowInt("刀剑等级", "flo_lv", "flo_lv_ge", 5, 1, 199, "1–199，判定固定为大于等于", true));
        p.addView(cLv);

        /* 卡：刷到什么时候停（一个数字阈值，官方状态名只做灰字提示） */
        LinearLayout cStop = subCard();
        cStop.addView(cardTitle("刷到什么时候停"));
        cStop.addView(cmpRowInt("気力值", "flo_kr", "flo_kr_ge", 100, 50, 100, ""));
        cStop.addView(cardNote("好调：50–80；\n绝好调：81–100；\n满花：100"));
        p.addView(cStop);

        /* 卡：符合疲劳设定值的刀剑自动卸装（二选一单选，放在轮间休息上面） */
        LinearLayout cUneq = subCard();
        cUneq.addView(cardTitle("自动卸装"));
        cUneq.addView(pillEither("是", "否", "flo_uneq", false));
        cUneq.addView(cardNote("第二轮起，队长気力达标后，换刀前会先卸掉它的刀装。"));
        p.addView(cUneq);

        /* 卡：流程（只有这一项，写法跟部队出阵那张「流程」里的同名行一致） */
        LinearLayout cFlow = subCard();
        cFlow.addView(cardTitle("流程"));
        cFlow.addView(numRowInlineBare("轮与轮之间休息（秒）", "flo_rest", 0, 0, 60, true));
        p.addView(cFlow);
    }

    /** 读小数参数：同一个键以前可能被存成整数/字符串，类型不一致直接 getFloat 会崩，这里统一转 */
    private float prefFloat(SharedPreferences sp, String key, float def) {
        try {
            Object v = sp.getAll().get(key);
            if (v instanceof Number) return ((Number) v).floatValue();
            if (v instanceof String) return Float.parseFloat((String) v);
        } catch (Throwable ignored) {}
        return def;
    }

    /** 读整数参数：老版本用浮点数存过同一个键，类型不一致会直接崩，这里两种都认 */
    private int prefInt(SharedPreferences sp, String key, int def) {
        try {
            return sp.getInt(key, def);
        } catch (Throwable t1) {
            try {
                return (int) Math.round(sp.getFloat(key, def));
            } catch (Throwable t2) {
                return def;
            }
        }
    }

    /** 造一颗胶囊：固定尺寸、单行不换行，字居中 */
    /** 二选一单选（是 / 否）：点一个另一个自动取消，永远留一个，key 存 true = 是 */
    private LinearLayout pillEither(final String yesText, final String noText,
                                    final String key, final boolean defYes) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        final java.util.List<TextView> pills = new java.util.ArrayList<>();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(3), 0, dp(2));
        boolean yes = sp.getBoolean(key, defYes);
        for (int i = 0; i < 2; i++) {
            final boolean isYes = i == 0;
            final TextView pill = new TextView(this);
            pill.setText(isYes ? yesText : noText);
            pill.setTextSize(12);
            pill.setSingleLine(true);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(6), 0, dp(6), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(28));
            lp.setMargins(0, 0, dp(6), 0);
            pill.setLayoutParams(lp);
            boolean on = (isYes == yes);
            pill.setSelected(on);
            paintPill(pill, on);
            pill.setOnClickListener(v -> {
                if (pill.isSelected()) return;                 /* 已经选中的那颗不再改，这组必须留一个 */
                for (TextView t : pills) {
                    boolean sel = (t == pill);
                    t.setSelected(sel);
                    paintPill(t, sel);
                }
                sp.edit().putBoolean(key, isYes).apply();
            });
            pills.add(pill);
            row.addView(pill);
        }
        return row;
    }

    private TextView makePill(final String name, final String key, final boolean on_by_default,
                              final java.util.List<TextView> pills) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        final TextView pill = new TextView(this);
        pill.setText(name);
        pill.setTextSize(12);
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(6), 0, dp(6), 0);
        pill.setLayoutParams(new LinearLayout.LayoutParams(dp(52), dp(28)));
        boolean on = sp.getBoolean(key, on_by_default);
        pill.setSelected(on);
        paintPill(pill, on);
        pills.add(pill);
        pill.setOnClickListener(v -> {
            boolean cur = pill.isSelected();
            if (cur) {
                int cnt = 0;
                for (TextView t : pills) if (t.isSelected()) cnt++;
                if (cnt <= 1) {
                    toast("这组至少要留一个：点一下别的再取消这项");
                    return;
                }
            }
            boolean n = !cur;
            pill.setSelected(n);
            paintPill(pill, n);
            sp.edit().putBoolean(key, n).apply();
        });
        return pill;
    }

    /** 胶囊横排一行（两三颗的时候用） */
    private LinearLayout pillGroup(final String[] names, final String[] keys,
                                   final boolean def, final int perRow) {
        final java.util.List<TextView> all = new java.util.ArrayList<>();
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(2), 0, dp(2));
        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(3), 0, dp(2));
                wrap.addView(row);
            }
            TextView pill = makePill(names[i], keys[i], i == 0, all);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) pill.getLayoutParams();
            lp.setMargins(0, 0, dp(6), 0);
            pill.setLayoutParams(lp);
            row.addView(pill);
        }
        return wrap;
    }

    /** 胶囊按行横排（游戏刀种顺序）：每行 cols 个，格宽等分，胶囊在格里撑满 */
    private LinearLayout pillRows(final String[] names, final String[] keys,
                                  final boolean def, final int cols) {
        final java.util.List<TextView> all = new java.util.ArrayList<>();
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(2), 0, dp(2));

        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            int c = i % cols;
            if (c == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(2), 0, dp(2));
                wrap.addView(row);
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(0, 0, c == cols - 1 ? 0 : dp(6), 0);
            cell.setLayoutParams(clp);
            TextView pill = makePill(names[i], keys[i], i == 0, all);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(28));
            pill.setLayoutParams(lp);
            cell.addView(pill);
            row.addView(cell);
            /* 这一行最后不满格时，补空位保持宽度一致 */
            if (c == cols - 1 || i == names.length - 1) {
                int filled = (i - (i / cols) * cols) + 1;
                for (int k = filled; k < cols; k++) {
                    LinearLayout blank = new LinearLayout(this);
                    blank.setLayoutParams(new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(blank);
                }
            }
        }
        return wrap;
    }

    /** 胶囊观感：选中实心主色白字，未选中浅底描边 */
    private void paintPill(TextView t, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        if (on) {
            g.setColor(C_MAIN);
            t.setTextColor(Theme.onPrimary());
            t.setTypeface(null, Typeface.BOLD);
        } else {
            g.setColor(Theme.c(0xFFF6F2F3));
            g.setStroke(dp(1), Theme.c(0xFFE2D6DA));
            t.setTextColor(Theme.c(0xFF6C6468));
            t.setTypeface(null, Typeface.NORMAL);
        }
        t.setBackground(g);
    }

    /** 纯数字行：和比较条件行同款（12 号名称 + 14 号粗体数值胶囊），保证字号统一 */
    private LinearLayout numRowUnit(final String label, final String key, final int def,
                                    final int min, final int max, final String unit) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(10), 0, dp(4));

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTypeface(null, Typeface.BOLD);
        l.setTextColor(C_TITLE);
        line.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView val = new TextView(this);
        val.setTextSize(14);
        val.setTypeface(null, Typeface.BOLD);
        val.setTextColor(Theme.c(0xFF27272A));
        val.setGravity(Gravity.CENTER);
        GradientDrawable vg = new GradientDrawable();
        vg.setColor(Theme.c(0xFFF6F2F3));
        vg.setCornerRadius(dp(7));
        vg.setStroke(dp(1), Theme.c(0xFFEDE3E6));
        val.setBackground(vg);
        val.setPadding(dp(8), 0, dp(8), 0);
        /* 框宽＝三位数字宽度＋左右各 8dp，数字居中，两边留白一样 */
        val.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(32)));
        line.addView(val);
        r.addView(line);

        final Runnable refresh = () -> {
            int v = Math.max(min, Math.min(max, prefInt(sp, key, def)));
            val.setText(v + unit);
        };
        refresh.run();

        val.setOnClickListener(v0 -> {
            final android.widget.EditText et = new android.widget.EditText(this);
            et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            et.setText(String.valueOf(Math.max(min, Math.min(max, prefInt(sp, key, def)))));
            et.setSelection(et.getText().length());
            new AlertDialog.Builder(this)
                    .setTitle(label + "（" + min + "–" + max + "）")
                    .setView(et)
                    .setPositiveButton("确定", (d2, w) -> {
                        try {
                            int n = Integer.parseInt(et.getText().toString().trim());
                            sp.edit().putInt(key, Math.max(min, Math.min(max, n))).apply();
                            refresh.run();
                        } catch (Throwable t) {
                            toast("请填数字");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        return r;
    }

    /** 比较条件行：左侧名称 + 右侧「≥ N / > N」，点右侧弹「大于 / 大于等于 + 填数字」 */
    private LinearLayout cmpRowInt(final String label, final String keyV, final String keyGe,
                                   final int def, final int min, final int max, final String note) {
        return cmpRowInt(label, keyV, keyGe, def, min, max, note, false);
    }

    /** @param titleLike true＝行名按卡片标题那样 13 号粗（这张卡片只有一行、没标题的地方用） */
    private LinearLayout cmpRowInt(final String label, final String keyV, final String keyGe,
                                   final int def, final int min, final int max, final String note,
                                   final boolean titleLike) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(10), 0, dp(4));

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(titleLike ? 13 : 12);
        l.setTypeface(null, titleLike ? Typeface.BOLD : Typeface.NORMAL);
        l.setTextColor(titleLike ? C_TITLE : C_TEXT);
        line.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView val = new TextView(this);
        val.setTextSize(14);
        val.setTypeface(null, Typeface.BOLD);
        val.setTextColor(Theme.c(0xFF27272A));
        val.setGravity(Gravity.CENTER);
        GradientDrawable vg = new GradientDrawable();
        vg.setColor(Theme.c(0xFFF6F2F3));
        vg.setCornerRadius(dp(7));
        vg.setStroke(dp(1), Theme.c(0xFFEDE3E6));
        val.setBackground(vg);
        val.setPadding(dp(8), 0, dp(8), 0);
        /* 框宽＝三位数字宽度＋左右各 8dp，数字居中，两边留白一样 */
        val.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(32)));

        /* 「≥」放在输入框外面、紧挨着框，框里只留数字 */
        TextView op = new TextView(this);
        op.setText("≥");
        op.setTextSize(14);
        op.setTypeface(null, Typeface.BOLD);
        op.setTextColor(C_MAIN_D);
        op.setPadding(0, 0, dp(6), 0);
        op.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(op);
        line.addView(val);
        r.addView(line);

        final Runnable refresh = () -> {
            int v = Math.max(min, Math.min(max, prefInt(sp, keyV, def)));
            val.setText(String.valueOf(v));
        };
        refresh.run();

        val.setOnClickListener(v0 -> {
            final int[] cur = {Math.max(min, Math.min(max, prefInt(sp, keyV, def)))};

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(14), dp(20), dp(2));

            TextView lab2 = new TextView(this);
            lab2.setText("大于等于多少（" + min + "–" + max + "）");
            lab2.setTextSize(12);
            lab2.setTextColor(C_SUB);
            box.addView(lab2);

            final android.widget.EditText et = new android.widget.EditText(this);
            et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            et.setText(String.valueOf(cur[0]));
            et.setSelection(et.getText().length());
            box.addView(et);

            new AlertDialog.Builder(this)
                    .setTitle(label)
                    .setView(box)
                    .setPositiveButton("确定", (d2, w) -> {
                        try {
                            int n = Integer.parseInt(et.getText().toString().trim());
                            sp.edit().putInt(keyV, Math.max(min, Math.min(max, n))).apply();
                            refresh.run();
                        } catch (Throwable t) {
                            toast("请填数字");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });

        if (note != null && note.length() > 0) r.addView(cardNote(note));
        return r;
    }

    /** 分页里的白卡片：参数统一装进卡片里，边界清楚一点 */
    private LinearLayout subCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setColor(C_CARD);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        c.setLayoutParams(lp);
        return c;
    }

    /** 卡片内标题：一律靠左 */
    private TextView cardTitle(String s) {
        return cardTitle((CharSequence) s);
    }

    /** 卡片标题 + 紧跟在文字右边的浅色小字提示（例如「（可多选）」） */
    private TextView cardTitle(CharSequence title, String hint) {
        android.text.SpannableStringBuilder sb =
                new android.text.SpannableStringBuilder(title).append(hint);
        int st = title.length(), en = sb.length();
        sb.setSpan(new android.text.style.ForegroundColorSpan(C_SUB), st, en,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.85f), st, en,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return cardTitle((CharSequence) sb);
    }

    private TextView cardTitle(CharSequence s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.c(0xFF27272A));
        t.setGravity(Gravity.START);
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }

    /** 卡片内说明文字 */
    private TextView cardNote(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(C_SUB);
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(5), 0, 0);
        return t;
    }

    /** 唤醒方式 = 二选一。0=启动游戏（只把游戏打开），1=登录本丸（打开并进到本丸） */
    public static final String KEY_WAKE_MODE = "wake_mode";
    private static final String[] WAKE_MODE_NAME = {"启动游戏", "登录本丸"};

    /** 唤醒方式前面的圆形选择键：一颗浮起来的小圆钮，点下去立刻缩一下再弹回（快、无多余动画） */
    private class WakeDot extends View {
        private boolean on;
        private final android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        WakeDot() {
            super(MainActivity.this);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setOn(boolean b) {
            on = b;
            invalidate();
        }

        /** 按下反馈：45ms 缩到 0.88，110ms 弹回 1.0，不做光环、不做回弹过冲 */
        void pulse() {
            animate().cancel();
            animate().scaleX(0.88f).scaleY(0.88f).setDuration(45)
                    .withEndAction(() -> animate().scaleX(1f).scaleY(1f)
                            .setDuration(110)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start())
                    .start();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float base = r * 0.74f;

            /* 底下垫一层很淡的投影，让它看起来是浮在卡片上的 */
            pt.setStyle(android.graphics.Paint.Style.FILL);
            pt.setShader(null);
            pt.setColor(0x1A000000);
            c.drawCircle(cx, cy + r * 0.09f, base, pt);

            /* 键身：选中就是实心玫粉，未选中是浅灰白 —— 一眼就能看出选的是哪个 */
            pt.setStyle(android.graphics.Paint.Style.FILL);
            pt.setShader(null);
            pt.setColor(on ? C_MAIN : Theme.c(0xFFF1ECEE));
            c.drawCircle(cx, cy, base, pt);

            /* 左上角一小块高光，做出球面凸起的感觉（不改主色） */
            pt.setShader(new android.graphics.RadialGradient(
                    cx - base * 0.38f, cy - base * 0.42f, base * 1.05f,
                    on ? 0x66FFFFFF : 0xAAFFFFFF, 0x00FFFFFF,
                    android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, base, pt);
            pt.setShader(null);

            /* 外圈描边：选中用更深的玫粉，未选中浅灰 */
            pt.setStyle(android.graphics.Paint.Style.STROKE);
            pt.setStrokeWidth(r * 0.10f);
            pt.setColor(on ? Theme.c(0xFFB04A63) : Theme.c(0xFFCFC4C8));
            c.drawCircle(cx, cy, base, pt);
        }
    }

    private void paintChoice(WakeDot dot, TextView name, int myMode, int curMode) {
        boolean on = myMode == curMode;
        dot.setOn(on);
        name.setTextColor(on ? C_MAIN_D : Theme.c(0xFF3A373B));
        name.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
    }

    /** 分页①：开始唤醒 —— 唤醒方式二选一 + 启动耐心 + 静音 + 就地试一次 */
    private void buildWakePanel(LinearLayout p) {
        p.addView(subNote("左侧「开始唤醒」的勾选是总开关：勾上=开始任务时由本 App 去碰游戏；"
                + "不勾=游戏由你自己开好，App 只按当前画面接着干。"
                + "如需手动启动游戏请点击下方【快捷选项】-【启动游戏】。"));

        /* 卡片零：区服（暂时只做显示，不允许更改；默认日服） */
        LinearLayout c0 = subCard();
        c0.addView(cardTitle("区服"));
        String[] srvName = {"日服", "国服"};
        for (int i = 0; i < 2; i++) {
            boolean on = (i == 0);           /* 默认选中日服，现在不允许改 */
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(7), dp(2), dp(7));

            WakeDot dot = new WakeDot();
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(21), dp(21));
            dlp.gravity = Gravity.CENTER_VERTICAL;
            dot.setLayoutParams(dlp);
            dot.setClickable(false);
            dot.setOn(on);

            TextView name = new TextView(this);
            name.setText(i == 0 ? "日服" : "国服（暂时待定）");
            name.setTextSize(13);
            name.setIncludeFontPadding(false);
            name.setTextColor(on ? C_MAIN_D : Theme.c(0xFF6B666A));
            name.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.setMargins(dp(9), 0, 0, 0);
            name.setLayoutParams(nlp);

            row.addView(dot);
            row.addView(name);
            c0.addView(row);                  /* 不给点击事件：现在不允许切换 */
        }

        TextView srvHelp = new TextView(this);
        srvHelp.setText("目前只能匹配日服，国服暂时待定。");
        srvHelp.setTextSize(11);
        srvHelp.setTextColor(C_SUB);
        srvHelp.setLineSpacing(dp(2), 1f);
        srvHelp.setPadding(0, dp(6), 0, 0);
        c0.addView(srvHelp);
        p.addView(c0);

        /* 卡片一：唤醒方式（二选一） */
        LinearLayout c1 = subCard();
        c1.addView(cardTitle("唤醒方式"));
        final int[] cur = {wakeModeOf(this)};
        final WakeDot[] dots = new WakeDot[2];
        final TextView[] names = new TextView[2];
        final java.util.List<Runnable> repaints = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final int mode = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(7), dp(2), dp(7));

            final WakeDot dot = new WakeDot();
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(21), dp(21));
            dlp.setMargins(0, 0, 0, 0);
            dlp.gravity = Gravity.CENTER_VERTICAL;
            dot.setLayoutParams(dlp);
            dot.setClickable(false);   /* 点击交给整行处理，点圆点本身也算点这一行 */
            dots[i] = dot;

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(dp(9), 0, 0, 0);
            col.setLayoutParams(clp);

            TextView name = new TextView(this);
            name.setText(WAKE_MODE_NAME[i]);
            name.setTextSize(13);
            name.setPadding(0, 0, 0, 0);
            name.setIncludeFontPadding(false);
            names[i] = name;
            col.addView(name);

            row.addView(dot);
            row.addView(col);
            row.setOnClickListener(v -> {
                boolean changed = cur[0] != mode;
                /* 先把界面反馈做完，再落盘 —— 以前先写配置，手感上会顿一下 */
                cur[0] = mode;
                for (Runnable r : repaints) r.run();
                dot.pulse();
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(KEY_WAKE_MODE, mode).apply();
                hotSaveCfg();
                VdService.logS("开始唤醒 · 唤醒方式 = " + WAKE_MODE_NAME[mode]
                        + (changed ? "（已切换）" : "（已是当前选项）")
                        + "（已热保存到「" + cfgCurName() + "」）");
            });
            c1.addView(row);
        }
        for (int i = 0; i < 2; i++) {
            final int mode = i;
            repaints.add(() -> paintChoice(dots[mode], names[mode], mode, cur[0]));
            repaints.get(i).run();
        }

        /* 两个选项下方统一说明各自的作用（不再逐行挂说明） */
        TextView wakeHelp = new TextView(this);
        wakeHelp.setText("启动游戏：只是打开游戏，不做任何操作。\n"
                + "登录本丸：启动游戏后登录到本丸界面。");
        wakeHelp.setTextSize(11);
        wakeHelp.setTextColor(C_SUB);
        wakeHelp.setLineSpacing(dp(2), 1f);
        wakeHelp.setPadding(0, dp(6), 0, 0);
        c1.addView(wakeHelp);

        p.addView(c1);

        /* 卡片二：启动耐心 */
        LinearLayout c2 = subCard();
        c2.addView(cardTitle("启动等待上限（分钟）"));
        final String[] opts = {"5", "10", "15", "20"};   /* 单位写在卡片标题里，按钮上只留数字 */
        final int[] secs = {300, 600, 900, 1200};
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] btns = new TextView[opts.length];
        int at = Math.max(0, Math.min(opts.length - 1,
                getSharedPreferences(PREF, MODE_PRIVATE).getInt("wake_timeout", 0)));
        Pilot.BOOT_TIMEOUT_SEC = secs[at];
        for (int i = 0; i < opts.length; i++) {
            final int k = i;
            TextView b = chip(opts[i]);
            b.setOnClickListener(v -> {
                for (int j = 0; j < opts.length; j++) paintChipBtn(btns[j], j == k);
                getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt("wake_timeout", k).apply();
                Pilot.BOOT_TIMEOUT_SEC = secs[k];
                hotSaveCfg();
                VdService.logS("开始唤醒：启动等待上限 = " + opts[k] + " 分钟"
                        + "（已热保存到「" + cfgCurName() + "」）");
            });
            btns[i] = b;
            row.addView(b);
        }
        for (int k = 0; k < opts.length; k++) paintChipBtn(btns[k], k == at);
        c2.addView(row);
        c2.addView(cardNote("只在「登录本丸」时生效：超过这个时间还没进本丸，就停下、存图、不乱点。"
                + "时间给足了不会拖慢正常启动 —— 一进本丸就立刻往下走，只有真的卡住才会等满。"
                + "冷启动、下载更新、公告页停留都可能拖时间，拿不准就往大了选。"));
        p.addView(c2);

        /* 账号安全声明：本 App 不碰账号密码、不代替登录 */
        LinearLayout safe = new LinearLayout(this);
        safe.setOrientation(LinearLayout.VERTICAL);
        safe.setPadding(dp(11), dp(9), dp(11), dp(9));
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(Theme.c(0xFFFDF3F6));
        sg.setCornerRadius(dp(10));
        sg.setStroke(dp(1), Theme.c(0xFFF0DCE3));
        safe.setBackground(sg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(10), 0, 0);
        safe.setLayoutParams(slp);

        TextView st = new TextView(this);
        st.setText("为了保证使用者的账号安全：本软件不接触、不保存、不代填任何账号密码，也不提供账号登录功能。"
                + "请先在本机把游戏账号自己登录好、进到游戏里，再回到这里开始任务。");
        st.setTextSize(11);
        st.setTextColor(Theme.c(0xFF8A5566));
        st.setLineSpacing(dp(3), 1f);
        safe.addView(st);
        p.addView(safe);
    }

    /* ================= 部队出阵：参数页（全部装在卡片里） ================= */

    /** 過去：8 个时代 */
    private static final String[] ERA_PAST = {"時代一 維新の記憶", "時代二 江戸の記憶", "時代三 織豊の記憶",
            "時代四 戦国の記憶", "時代五 武家の記憶", "時代六 池田屋の記憶", "時代七 延享の記憶",
            "時代八 青野原の記憶"};
    private static final String[][] MAPS_PAST = {
            {"函館", "会津", "宇都宮", "鳥羽"},
            {"鳥羽", "江戸", "江戸元禄", "大阪"},
            {"関ヶ原", "本能寺", "越前", "安土"},
            {"長篠", "三方ヶ原", "桶狭間", "京都西陣"},
            {"鎌倉", "博多湾", "墨俣", "厚樫山"},
            {"市中", "三条大橋", "池田屋二階", "池田屋一階"},
            {"江戸新橋", "江戸白金台", "江戸城下", "江戸城内"},
            {"阿弥陀ヶ峰", "上田城", "青野原", "五条"}};
    /** 異去：只有 維新の記憶 / 江戸の記憶 两个时代 */
    private static final String[] ERA_IKYO = {"維新の記憶", "江戸の記憶"};
    private static final String[][] MAPS_IKYO = {
            {"函館", "会津", "宇都宮", "鳥羽"},
            {"鳥羽", "江戸", "江戸元禄", "大阪冬の陣"}};
    private static final String[] ERA_NUM = {"一", "二", "三", "四", "五", "六", "七", "八"};

    private int eraCount(int mode) {
        return mode == 0 ? ERA_PAST.length : ERA_IKYO.length;
    }

    /** 卡片上：第一行「时代X」，第二行只写地名（去掉「の記憶 / 記憶」） */
    private String eraLabel(int mode, int i) {
        String base = (mode == 0 ? ERA_PAST[i].substring(4) : ERA_IKYO[i])
                .replace("の記憶", "").replace("記憶", "");
        return "时代" + ERA_NUM[i] + "\n" + base;
    }

    private String eraFullName(int mode, int i) {
        return mode == 0 ? ERA_PAST[i] : ERA_IKYO[i];
    }

    private String[] eraMaps(int mode, int i) {
        return mode == 0 ? MAPS_PAST[i] : MAPS_IKYO[i];
    }

    /** 地图卡上：第一行「地图X」，第二行地名（跟时代卡同样排法） */
    private String mapLabel(int i, String name) {
        return "地图" + ERA_NUM[i] + "\n" + name;
    }
    private static final String[] FORM_NAMES = {"鱼鳞", "横队", "雁行", "鹤翼", "方阵", "逆行"};

    /* ======================= 限时活动 ======================= */

    static final String[] EV_KINDS = {"陸地連隊戦", "地下に眠る千両箱", "秘宝の里", "江戸城"};

    /** 限时活动页存参数：热保存 + 打日志 */
    private void evSave(String what, String value) {
        hotSaveCfg();
        VdService.logS("限时活动 · " + what + " = " + value
                + "（已热保存到「" + cfgCurName() + "」）");
    }

    /** 一组等宽胶囊，按 perRow 排；不足一行的用不可见占位撑宽 */
    private LinearLayout chipGrid(final String[] labels, final int perRow, int sel,
                                  final java.util.function.IntConsumer onPick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView[] bs = new TextView[labels.length];
        for (int r = 0; r * perRow < labels.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < perRow; c++) {
                int i = r * perRow + c;
                if (i < labels.length) {
                    final int idx = i;
                    TextView b = chip(labels[i]);
                    b.setOnClickListener(v -> {
                        for (int k = 0; k < labels.length; k++) paintChipBtn(bs[k], k == idx);
                        onPick.accept(idx);
                    });
                    bs[idx] = b;
                    row.addView(b);
                } else {
                    TextView pad = new TextView(this);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    plp.setMargins(dp(2), dp(3), dp(2), dp(3));
                    pad.setLayoutParams(plp);
                    row.addView(pad);
                }
            }
            box.addView(row);
        }
        for (int k = 0; k < labels.length; k++) paintChipBtn(bs[k], k == sel);
        return box;
    }

    /** 「限时活动」页：活动 / 难度 / 部队 / 换队长 / 刀装 / 流程 / 手形 */
    private void buildEventPanel(LinearLayout p) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        /* 卡片：活动选择（标题和当前活动同一行，选中值用主题粉色） */
        LinearLayout cAct = subCard();
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView actLabel = new TextView(this);
        actLabel.setText("活动选择");
        actLabel.setTextSize(13);
        actLabel.setTypeface(null, Typeface.BOLD);
        actLabel.setTextColor(C_TITLE);
        actLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        actRow.addView(actLabel);

        final int curKind = Math.max(0, Math.min(EV_KINDS.length - 1, sp.getInt("ev_kind", 0)));
        final TextView actVal = new TextView(this);
        actVal.setText(EV_KINDS[curKind] + "  ▾");
        actVal.setTextSize(13);
        actVal.setTypeface(null, Typeface.BOLD);
        actVal.setTextColor(C_MAIN_D);
        actVal.setSingleLine(true);
        actVal.setGravity(Gravity.CENTER_VERTICAL);
        actVal.setPadding(dp(6), dp(6), dp(2), dp(6));
        actRow.addView(actVal);
        cAct.addView(actRow);

        /* 下面的参数跟着所选活动走，切活动就整套重画 */
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        actVal.setOnClickListener(v -> {
            String[] items = new String[EV_KINDS.length];
            int now = Math.max(0, Math.min(EV_KINDS.length - 1, sp.getInt("ev_kind", 0)));
            for (int i = 0; i < EV_KINDS.length; i++) {
                items[i] = EV_KINDS[i] + (i == now ? "（当前）" : "");
            }
            new AlertDialog.Builder(this)
                    .setTitle("选择活动")
                    .setItems(items, (d, which) -> {
                        actVal.setText(EV_KINDS[which] + "  ▾");
                        sp.edit().putInt("ev_kind", which).apply();
                        evSave("活动选择", EV_KINDS[which]);
                        fillEventBody(body, which);
                    })
                    .show();
        });

        p.addView(cAct);
        p.addView(body);
        fillEventBody(body, curKind);
    }

    /** 活动切换后重画下面的参数区：目前只有「陸地連隊戦」这套 */
    private void fillEventBody(LinearLayout body, int kind) {
        body.removeAllViews();
        if (kind == 0) {
            buildEventRenrentai(body);
            return;
        }
        LinearLayout c = subCard();
        c.addView(cardTitle(EV_KINDS[kind]));
        c.addView(cardNote("这套活动的参数还没定，先把上面切回「陸地連隊戦」看现有设置。"));
        body.addView(c);
    }

    /** 陸地連隊戦 那一整套参数 */
    private void buildEventRenrentai(LinearLayout p) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        /* 卡片：難易度 */
        LinearLayout cDiff = subCard();
        cDiff.addView(cardTitle("難易度"));
        final String[] diffs = {"E1 易", "E2 普", "E3 難", "E4 超難"};
        cDiff.addView(chipGrid(diffs, 2, Math.max(0, Math.min(3, sp.getInt("ev0_diff", 3))),
                i -> {
                    sp.edit().putInt("ev0_diff", i).apply();
                    evSave("難易度", diffs[i]);
                }));
        p.addView(cDiff);

        /* 卡片：选择部队 */
        LinearLayout cTeam = subCard();
        cTeam.addView(cardTitle("选择部队"));
        final String[] teams = {"一", "二", "三", "四", "五"};
        cTeam.addView(chipGrid(teams, 5, Math.max(0, Math.min(4, sp.getInt("ev0_team", 0))),
                i -> {
                    sp.edit().putInt("ev0_team", i).apply();
                    evSave("选择部队", "部队" + teams[i]);
                }));
        p.addView(cTeam);

        /* 卡片：自动更换队长 */
        LinearLayout cCap = subCard();
        cCap.addView(cardTitle("自动更换队长"));
        cCap.addView(settingToggle("开启自动更换", "ev0_chg_cap", true,
                "到部隊選択界面时，把気力最低（最累）的那把刀换到队长位"));
        cCap.addView(numRowInlineBare("每刷几次图换一次", "ev0_chg_every", 1, 1, 99, true));
        p.addView(cCap);

        /* 卡片：刀装不全弹警告时 */
        LinearLayout cKasou = subCard();
        cKasou.addView(cardTitle("刀装不全弹警告时"));
        final String[] kasou = {"照常出阵", "取消并停手"};
        cKasou.addView(chipGrid(kasou, 2, Math.max(0, Math.min(1, sp.getInt("ev0_kasou", 1))),
                i -> {
                    sp.edit().putInt("ev0_kasou", i).apply();
                    evSave("刀装不全弹警告时", kasou[i]);
                }));
        p.addView(cKasou);

        /* 卡片：流程 */
        LinearLayout cFlow = subCard();
        cFlow.addView(cardTitle("流程"));
        cFlow.addView(numRowInlineBare("轮与轮之间休息（秒）", "ev0_rest", 1, 0, 60, true));
        cFlow.addView(numRowInlineBare("整套流程循环几次", "ev0_loop", 2, 0, 999, true));
        cFlow.addView(cardNote("循环次数填 0 = 一直刷，直到你点停止。"));
        p.addView(cFlow);

        /* 卡片：通行手形不足自动补充 */
        LinearLayout cTicket = subCard();
        cTicket.addView(cardTitle("通行手形不足自动补充"));
        cTicket.addView(settingToggle("开启自动补充", "ev0_ticket_on", false,
                "手形不够时去补充页补到下面这个数量，再回来继续刷"));
        cTicket.addView(numRowInlineBare("补充手形数量", "ev0_ticket_num", 99, 1, 99, true));
        cTicket.addView(cardNote("数量 1~99，超范围会自动拉回边界。"));
        p.addView(cTicket);

        /* 卡片：说明 */
        LinearLayout cInfo = subCard();
        cInfo.addView(cardTitle("说明"));
        cInfo.addView(cardNote("陸地連隊戦为虚拟伤害、门票制，四档常规难度加一档隐藏难度（乱）。"));
        p.addView(cInfo);
    }

    /** 「部队出阵」页：出阵目标 / 部队 / 出阵前手入 / 流程 / 战斗，五张卡片 */
    private void buildSortiePanel(LinearLayout p) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        /* 时代、地图各自一张卡：先建好，区域切换时要能整套重画 */
        LinearLayout cEra = subCard();
        cEra.addView(cardTitle("选择时代"));
        LinearLayout eraBox = new LinearLayout(this);
        eraBox.setOrientation(LinearLayout.VERTICAL);
        cEra.addView(eraBox);

        LinearLayout cMap = subCard();
        cMap.addView(cardTitle("选择地图"));
        LinearLayout mapBox = new LinearLayout(this);
        mapBox.setOrientation(LinearLayout.VERTICAL);
        cMap.addView(mapBox);

        final TargetHolder tgt = new TargetHolder(eraBox, mapBox);
        int curMode = sp.getInt("mode", 0);
        tgt.fill(curMode);

        /* 卡片：出阵区域（跟「活动选择」一样：左边标题，右边当前值带 ▾，点了弹列表单选） */
        LinearLayout cMode = subCard();
        LinearLayout mrow = new LinearLayout(this);
        mrow.setOrientation(LinearLayout.HORIZONTAL);
        mrow.setGravity(Gravity.CENTER_VERTICAL);

        TextView mLabel = new TextView(this);
        mLabel.setText("出阵区域");
        mLabel.setTextSize(13);
        mLabel.setTypeface(null, Typeface.BOLD);
        mLabel.setTextColor(C_TITLE);
        mLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        mrow.addView(mLabel);

        final String[] modes = {"過去", "異去"};
        final int curMode2 = Math.max(0, Math.min(1, sp.getInt("mode", 0)));
        final TextView modeVal = new TextView(this);
        modeVal.setText(modes[curMode2] + "  ▾");
        modeVal.setTextSize(13);
        modeVal.setTypeface(null, Typeface.BOLD);
        modeVal.setTextColor(C_MAIN_D);
        modeVal.setSingleLine(true);
        modeVal.setGravity(Gravity.CENTER_VERTICAL);
        modeVal.setPadding(dp(6), dp(6), dp(2), dp(6));
        mrow.addView(modeVal);
        cMode.addView(mrow);

        modeVal.setOnClickListener(v -> {
            int now = Math.max(0, Math.min(1, sp.getInt("mode", 0)));
            String[] items = new String[modes.length];
            for (int i = 0; i < modes.length; i++) {
                items[i] = modes[i] + (i == now ? "（当前）" : "");
            }
            new AlertDialog.Builder(this)
                    .setTitle("选择出阵区域")
                    .setItems(items, (d, which) -> {
                        modeVal.setText(modes[which] + "  ▾");
                        sp.edit().putInt("mode", which).apply();
                        saveSortie("出阵区域", modes[which]);
                        tgt.fill(which);   /* 過去 8 个时代，異去 只有 2 个，整套重画 */
                    })
                    .show();
        });
        p.addView(cMode);
        p.addView(cEra);
        p.addView(cMap);

        /* 卡片：选择部队 */
        LinearLayout cTeam = subCard();
        cTeam.addView(cardTitle("选择部队"));
        LinearLayout tr = new LinearLayout(this);
        tr.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] teamB = new TextView[5];
        String[] teamNames = {"一", "二", "三", "四", "五"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView b = chip(teamNames[i]);
            b.setOnClickListener(v -> {
                for (int k = 0; k < 5; k++) paintChipBtn(teamB[k], k == idx);
                sp.edit().putInt("team", idx).apply();
                saveSortie("部队", "部队" + teamNames[idx]);
            });
            teamB[i] = b;
            tr.addView(b);
        }
        int curTeam = sp.getInt("team", 0);
        for (int k = 0; k < 5; k++) paintChipBtn(teamB[k], k == curTeam);
        cTeam.addView(tr);
        p.addView(cTeam);

        /* 卡片：自动更换队长（与限时活动页「陸地連隊戦」里那张一致） */
        LinearLayout cCap = subCard();
        cCap.addView(cardTitle("自动更换队长"));
        cCap.addView(settingToggle("开启自动更换", "chg_cap", true,
                "到部隊選択界面时，把気力最低（最累）的那把刀换到队长位"));
        cCap.addView(numRowInlineBare("每刷几次图换一次", "chg_every", 1, 1, 99, true));

        p.addView(cCap);

        /* 卡片：出阵前先手入 */
        LinearLayout cRep = subCard();
        LinearLayout repRow = settingToggle("开启手入", "rep_on", false,
                "时机：回到本丸后、下一次出阵前执行；关掉就直接出阵");
        /* 这张卡片没有标题，首行把为标题留出来的上间距收掉，跟其它卡片看起来一致 */
        repRow.setPadding(0, 0, 0, dp(3));
        cRep.addView(repRow);
        cRep.addView(settingToggle("使用加速符", "rep_ticket", false, ""));
        cRep.addView(numRowInlineBare("手入几把刀", "rep_count", 1, 1, 6, true));
        cRep.addView(cardNote("对哪些状态的手入（可多选）"));
        final int[] states = {sp.getInt("rep_states", 4)};
        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] stNames = {"軽傷", "中傷", "重傷"};
        final int[] stBits = {1, 2, 4};
        for (int i = 0; i < 3; i++) {
            final int bit = stBits[i];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(0, dp(4), dp(10), dp(4));
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            final TextView box = new TextView(this);
            box.setGravity(Gravity.CENTER);
            box.setTextSize(12);
            box.setTypeface(null, Typeface.BOLD);
            box.setLayoutParams(new LinearLayout.LayoutParams(dp(19), dp(19)));
            box.setSelected((states[0] & bit) != 0);
            paintToggleBox(box, box.isSelected());

            TextView nm = new TextView(this);
            nm.setText(stNames[i]);
            nm.setTextSize(12);
            nm.setTextColor(C_TEXT);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.setMargins(dp(7), 0, 0, 0);
            nm.setLayoutParams(nlp);

            item.addView(box);
            item.addView(nm);
            item.setOnClickListener(v -> {
                boolean on = !box.isSelected();
                box.setSelected(on);
                paintToggleBox(box, on);
                states[0] = on ? (states[0] | bit) : (states[0] & ~bit);
                sp.edit().putInt("rep_states", states[0]).apply();
                saveSortie("手入状态", descStates(states[0]));
            });
            stRow.addView(item);
        }
        cRep.addView(stRow);
        p.addView(cRep);

        /* 卡片：流程 */
        LinearLayout cFlow = subCard();
        cFlow.addView(cardTitle("流程"));
        cFlow.addView(numRowInlineBare("经过战斗点次数", "battle_points", 20, 1, 200, true));
        cFlow.addView(numRowInlineBare("轮与轮之间休息（秒）", "round_rest", 1, 0, 60, true));
        cFlow.addView(numRowInlineBare("整套流程循环几次", "loop_times", 2, 0, 999, true));
        cFlow.addView(cardNote("0 表示一直刷，直到你点「停止任务」。存图与日志会照常记录，方便回看每一轮。"));
        p.addView(cFlow);

        /* 卡片：刀装不全弹警告时 */
        LinearLayout cWarn = subCard();
        cWarn.addView(cardTitle("刀装不全弹警告时"));
        LinearLayout wr = new LinearLayout(this);
        wr.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] warnB = new TextView[2];
        String[] warnNames = {"照常出阵", "取消并暂停"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView b = chip(warnNames[i]);
            b.setOnClickListener(v -> {
                for (int k = 0; k < 2; k++) paintChipBtn(warnB[k], k == idx);
                sp.edit().putInt("kasou_policy", idx).apply();
                saveSortie("刀装警告", warnNames[idx]);
            });
            warnB[i] = b;
            wr.addView(b);
        }
        int curWarn = sp.getInt("kasou_policy", 0);
        for (int k = 0; k < 2; k++) paintChipBtn(warnB[k], k == curWarn);
        cWarn.addView(wr);
        p.addView(cWarn);

        /* 卡片：弹阵型选择时的默认阵型 */
        LinearLayout cForm = subCard();
        cForm.addView(cardTitle("弹阵型选择时的默认阵型"));
        final TextView[] formB = new TextView[6];
        for (int row = 0; row < 2; row++) {
            LinearLayout fr = new LinearLayout(this);
            fr.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                final int i = row * 3 + col;
                TextView b = chip(FORM_NAMES[i]);
                b.setOnClickListener(v -> {
                    for (int k = 0; k < 6; k++) paintChipBtn(formB[k], k == i);
                    sp.edit().putInt("form", i).apply();
                    saveSortie("默认阵型", FORM_NAMES[i]);
                });
                formB[i] = b;
                fr.addView(b);
            }
            cForm.addView(fr);
        }
        int curForm = sp.getInt("form", 0);
        for (int k = 0; k < 6; k++) paintChipBtn(formB[k], k == curForm);
        p.addView(cForm);

        /* 卡片：战斗时自动连点屏幕底部 */
        LinearLayout cTap = subCard();
        cTap.addView(cardTitle("战斗时自动连点屏幕底部"));
        cTap.addView(settingToggle("开启自动连点", "tap_auto", true,
                "战斗动画里连点底部把演出推过去，不点任何按钮"));
        cTap.addView(numRowInlineBare("连点间隔（秒）", "tap_gap", 0.5f, 0.1f, 5f, false));
        p.addView(cTap);

    }

    /** 时代 / 地图两段会随「過去 / 異去」整套变，抽成一个整体，切换时重建 */
    private class TargetHolder {
        private final LinearLayout eraBox, mapBox;

        TargetHolder(LinearLayout eraBox, LinearLayout mapBox) {
            this.eraBox = eraBox;
            this.mapBox = mapBox;
        }

        void fill(final int mode) {
            final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
            final String eraKey = mode == 0 ? "era" : "era_ikyo";
            int n = eraCount(mode);
            int curEra = Math.max(0, Math.min(n - 1, sp.getInt(eraKey, 0)));

            eraBox.removeAllViews();
            final TextView[] bs = new TextView[n];
            /* 一行固定四格：過去摆满八张，異去只有两张就占前两格，卡片大小完全一致 */
            final int perRow = 4;
            for (int r = 0; r * perRow < n; r++) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int cIdx = 0; cIdx < perRow; cIdx++) {
                    int i = r * perRow + cIdx;
                    if (i < n) {
                        final int idx = i;
                        TextView b = chip(eraLabel(mode, idx));
                        b.setTextSize(11);
                        b.setOnClickListener(v -> {
                            for (int k = 0; k < n; k++) paintChipBtn(bs[k], k == idx);
                            sp.edit().putInt(eraKey, idx).apply();
                            if (mode == 0) Pilot.ERA = idx;
                            saveSortie("时代", eraFullName(mode, idx) + (mode == 0 ? "" : "（異去）"));
                            fillMaps(mode, idx);
                        });
                        bs[idx] = b;
                        row.addView(b);
                    } else {
                        /* 空位：不可见，只用来占住同样的宽度 */
                        TextView pad = new TextView(MainActivity.this);
                        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0,
                                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                        plp.setMargins(dp(2), dp(3), dp(2), dp(3));
                        pad.setLayoutParams(plp);
                        row.addView(pad);
                    }
                }
                eraBox.addView(row);
            }
            for (int k = 0; k < n; k++) paintChipBtn(bs[k], k == curEra);
            fillMaps(mode, curEra);
        }

        void fillMaps(final int mode, final int era) {
            final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
            final String mapKey = mode == 0 ? "map" : "map_ikyo";
            final String[] names = eraMaps(mode, era);
            int curMap = Math.max(0, Math.min(3, sp.getInt(mapKey, 0)));

            mapBox.removeAllViews();
            final TextView[] bs = new TextView[4];
            /* 一行两格、共两行：字号和「出阵区域」的胶囊一致（默认 12sp），
               顺序仍是先左后右、先上后下 = 第 1~4 图 */
            final int perRow = 2;
            for (int r = 0; r * perRow < 4; r++) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(1), 0, 0);
                row.setLayoutParams(rlp);
                for (int cIdx = 0; cIdx < perRow; cIdx++) {
                    final int idx = r * perRow + cIdx;
                    TextView b = chip(mapLabel(idx, names[idx]));
                    b.setTextSize(11);      /* 跟时代卡一样两行：第一行「地图X」，第二行地名 */
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    lp.setMargins(dp(2), dp(4), dp(2), dp(4));
                    b.setLayoutParams(lp);
                    b.setOnClickListener(v -> {
                        for (int k = 0; k < 4; k++) paintChipBtn(bs[k], k == idx);
                        sp.edit().putInt(mapKey, idx).apply();
                        if (mode == 0) Pilot.MAP = idx;
                        saveSortie("地图", "第" + (idx + 1) + "图 " + names[idx]);
                    });
                    bs[idx] = b;
                    row.addView(b);
                }
                mapBox.addView(row);
            }
            for (int k = 0; k < 4; k++) paintChipBtn(bs[k], k == curMap);
        }
    }

    /** 出阵页改了参数：热保存 + 打日志（统一格式，方便回看） */
    private void saveSortie(String what, String value) {
        hotSaveCfg();
        VdService.logS("部队出阵 · " + what + " = " + value
                + "（已热保存到「" + cfgCurName() + "」）");
    }

    private String descStates(int bits) {
        StringBuilder sb = new StringBuilder();
        if ((bits & 1) != 0) sb.append("軽傷 ");
        if ((bits & 2) != 0) sb.append("中傷 ");
        if ((bits & 4) != 0) sb.append("重傷 ");
        return sb.length() == 0 ? "都不手入" : sb.toString().trim();
    }

    /** 带开关标题行：标题 + 右侧开关按钮，下面一行小字说明 */
    /** 开关类参数行：只有右边那颗开关本身能点，标题和说明文字都不响应（防误触） */
    private LinearLayout settingToggle(final String label, final String key, boolean def, final String desc) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(9), 0, dp(3));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTypeface(null, Typeface.BOLD);
        l.setTextColor(C_TEXT);
        head.addView(l, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = themeSwitch();
        final SharedPreferences spT = getSharedPreferences(PREF, MODE_PRIVATE);
        sw.setChecked(spT.getBoolean(key, def));
        head.addView(sw);
        r.addView(head);

        TextView d = new TextView(this);
        if (desc != null && desc.length() > 0) {
            d.setText(desc);
            d.setTextSize(11);
            d.setTextColor(C_SUB);
            d.setLineSpacing(dp(2), 1f);
            d.setPadding(0, dp(3), 0, 0);
            r.addView(d);
        }

        /* 勾选写盘只走这一处：点开关本身、点整行都到这里，不会重复保存 */
        sw.setOnCheckedChangeListener((v, on) -> {
            spT.edit().putBoolean(key, on).apply();
            saveSortie(label, on ? "开" : "关");
        });
        return r;
    }

    /** 数字行：说明 + 减 + 数值 + 加；点数值弹输入框，可直接填（连点间隔这种小数就这样填） */
    private LinearLayout numRow(final String label, final String key, final float def,
                                final float min, final float max, final float step,
                                final boolean integer) {
        return numRow(label, key, def, min, max, step, integer, false);
    }

    /**
     * @param inline true=说明和数值挤在同一行（只有「流程」那几项这样用）；
     *               false=说明占满一行、数值另起一行靠右，说明不会被压窄
     */
    /** 只有数字框、没有加减号的那种（说明占一行、数字框换行靠右） */
    private LinearLayout numRowBare(final String label, final String key, final float def,
                                    final float min, final float max, final boolean integer) {
        return numRowImpl(label, key, def, min, max, 1, integer, false, false);
    }

    /** 说明和数字框同一行、但只有数字框（流程里短一点的几条用） */
    private LinearLayout numRowInlineBare(final String label, final String key, final float def,
                                          final float min, final float max, final boolean integer) {
        return numRowImpl(label, key, def, min, max, 1, integer, true, false);
    }

    private LinearLayout numRow(final String label, final String key, final float def,
                                final float min, final float max, final float step,
                                final boolean integer, final boolean inline) {
        return numRowImpl(label, key, def, min, max, step, integer, inline, true);
    }

    private LinearLayout numRowImpl(final String label, final String key, final float def,
                                final float min, final float max, final float step,
                                final boolean integer, final boolean inline, final boolean showBtns) {
        final SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(inline ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        r.setGravity(inline ? Gravity.CENTER_VERTICAL : Gravity.START);
        r.setPadding(0, dp(10), 0, dp(4));

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(12);
        l.setTextColor(C_TEXT);
        l.setLineSpacing(dp(2), 1f);
        if (inline) {
            l.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            l.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        r.addView(l);

        /* 数值那一组（减 / 数值 / 加）：非 inline 时单独塞进第二行，靠右 */
        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setGravity(Gravity.CENTER_VERTICAL);
        if (!inline) {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.gravity = Gravity.END;
            clp.topMargin = dp(7);
            ctrl.setLayoutParams(clp);
        }

        final TextView minus = numBtn("−");
        final TextView plus = numBtn("+");
        final TextView val = new TextView(this);
        val.setTextSize(14);
        val.setTypeface(null, Typeface.BOLD);
        val.setTextColor(Theme.c(0xFF27272A));
        val.setGravity(Gravity.CENTER);
        GradientDrawable vg = new GradientDrawable();
        vg.setColor(Theme.c(0xFFF6F2F3));
        vg.setCornerRadius(dp(7));
        vg.setStroke(dp(1), Theme.c(0xFFEDE3E6));
        val.setBackground(vg);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(54), dp(34));
        vlp.setMargins(dp(6), 0, dp(6), 0);
        val.setLayoutParams(vlp);

        final java.util.function.Consumer<Float> commit = v -> {
            float c = Math.max(min, Math.min(max, v == null ? def : v));
            sp.edit().putFloat(key, c).apply();
            val.setText(fmt(c, integer));
            saveSortie(label, fmt(c, integer));
        };
        val.setText(fmt(prefFloat(sp, key, def), integer));

        minus.setOnClickListener(v -> commit.accept(prefFloat(sp, key, def) - step));
        plus.setOnClickListener(v -> commit.accept(prefFloat(sp, key, def) + step));
        val.setOnClickListener(v -> {
            final android.widget.EditText et = new android.widget.EditText(this);
            et.setInputType(integer ? android.text.InputType.TYPE_CLASS_NUMBER
                    : android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            et.setText(fmt(prefFloat(sp, key, def), integer));
            et.setSelection(et.getText().length());
            new AlertDialog.Builder(this)
                    .setTitle(label)
                    .setView(et)
                    .setPositiveButton("确定", (d2, w) -> {
                        try {
                            commit.accept(Float.parseFloat(et.getText().toString().trim()));
                        } catch (Throwable t) {
                            toast("请填数字");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });

        if (showBtns) ctrl.addView(minus);
        ctrl.addView(val);
        if (showBtns) ctrl.addView(plus);
        r.addView(ctrl);
        return r;
    }

    private TextView numBtn(String s) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextSize(15);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Theme.c(0xFF4A4548));
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.c(0xFFF1ECEE));
        g.setCornerRadius(dp(7));
        b.setBackground(g);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        return b;
    }

    private String fmt(float v, boolean integer) {
        if (integer) return String.valueOf(Math.round(v));
        String t = String.format(Locale.US, "%.1f", v);
        return t;
    }

    private TextView chip(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), dp(3), dp(2), dp(3));
        t.setLayoutParams(lp);
        return t;
    }

    private void paintChipBtn(TextView t, boolean on) {
        if (t == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(9));
        g.setColor(on ? C_MAIN : Theme.c(0xFFF2EEEF));
        t.setBackground(g);
        t.setTextColor(on ? Theme.onPrimary() : Theme.c(0xFF686266));
        t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
    }

    private TextView subTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.c(0xFF27272A));
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }

    private TextView subLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(C_SUB);
        t.setPadding(0, dp(12), 0, dp(2));
        return t;
    }

    private TextView subNote(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(C_SUB);
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    /* ======================= 日志页 ======================= */

    private View pageLog() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(C_CARD);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        c.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        /* 面板只放客户要看的东西：一行状态 + 每个任务一张卡；详细日志只进 log/ 的文件 */
        View spacer = new View(this);
        head.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));

        TextView clear = miniBtn("清除所有日志", true);
        clear.setOnClickListener(v -> confirmClear());
        head.addView(clear);
        c.addView(head);

        logCards = new LinearLayout(this);
        logCards.setOrientation(LinearLayout.VERTICAL);
        logCards.setPadding(dp(2), dp(8), dp(2), dp(2));

        /* 日志区：ScrollView + 右下角「↓ 最新」浮标。
           用户往上翻看历史时不能被新日志拽回底部；想回底部点浮标一次到位。 */
        FrameLayout logWrap = new FrameLayout(this);
        logWrap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        logScroll = new ScrollView(this);
        logScroll.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        logScroll.addView(logCards);
        /* 只在「你自己往上翻」时才让浮标出现：
           程序自己滚到底、换文本时的中间态一律不参与判断，否则贴底看日志会一直闪。 */
        logScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (logRefreshing || btnLogLatest == null) return;
            View ch = logScroll.getChildAt(0);
            int gap = ch == null ? 0 : ch.getBottom() - (logScroll.getHeight() + y);
            if (gap <= dp(24)) {
                logAtBottom = true;
                btnLogLatest.setVisibility(View.GONE);
            } else if (y < oy) {
                logAtBottom = false;
                btnLogLatest.setVisibility(View.VISIBLE);
            }
        });
        logWrap.addView(logScroll);

        btnLogLatest = new TextView(this);
        btnLogLatest.setText("↓ 最新");
        btnLogLatest.setTextSize(11);
        btnLogLatest.setGravity(Gravity.CENTER);
        btnLogLatest.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable jg = new GradientDrawable();
        jg.setCornerRadius(dp(14));
        jg.setColor(Theme.c(0xFFF7D6DE));
        btnLogLatest.setBackground(jg);
        btnLogLatest.setTextColor(Theme.c(0xFFB24854));
        btnLogLatest.setVisibility(View.GONE);
        btnLogLatest.setOnClickListener(v -> jumpLogLatest());
        FrameLayout.LayoutParams jlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        jlp.setMargins(0, 0, dp(10), dp(10));
        btnLogLatest.setLayoutParams(jlp);
        logWrap.addView(btnLogLatest);

        c.addView(logWrap);
        logCard = c;
        return c;
    }

    /** 全 App 统一开关造型：跟「后台模式」那一颗同款系统 Switch，配色换成主题的灰粉 */
    Switch themeSwitch() {
        Switch s = new Switch(this);
        int thumbOn = C_MAIN, thumbOff = Theme.c(0xFFF6F1F3);
        int trackOn = Theme.c(0xFFE7C3CC), trackOff = Theme.c(0xFFE4DEE0);
        s.setThumbTintList(new ColorStateList(
                new int[][]{ {android.R.attr.state_checked}, {} },
                new int[]{ thumbOn, thumbOff }));
        s.setTrackTintList(new ColorStateList(
                new int[][]{ {android.R.attr.state_checked}, {} },
                new int[]{ trackOn, trackOff }));
        return s;
    }

    private TextView miniBtn(String s, boolean danger) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(9));
        g.setColor(danger ? Theme.c(0xFFFDF1F3) : Theme.c(0xFFF4F0F2));
        t.setBackground(g);
        t.setTextColor(danger ? Theme.c(0xFFB24854) : Theme.c(0xFF5C565A));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(6), 0, 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    private void confirmClear() {
        String stat = "读取中…";
        try { stat = core == null ? "读取中…" : core.cacheStat(); } catch (Throwable ignored) {}
        new AlertDialog.Builder(this)
                .setTitle("清除缓存？")
                .setMessage("会删掉运行日志、出错截图、地图标定图和课表图。\n"
                        + "采集数据和设置不受影响。\n\n当前占用：" + stat)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认清除", (d, w) -> {
                    runBg(() -> {
                        String r = (core == null ? "清除失败：服务没起来" : core.cleanOutput());
                        getSharedPreferences(PREF, MODE_PRIVATE).edit()   /* 手动清完，7 天倒计时重新算 */
                                .putLong(KEY_LAST_CLEAN, System.currentTimeMillis()).apply();
                        VdService.clearAllLogs();   /* 内存缓冲 + 私有目录那份一起清，否则日志会“复活” */
                        VdService.logS(r);
                        ui.post(() -> {
                            lastCardsVer = -1;
                            refreshLogText();
                            refreshSettings();
                            toast("已清除");
                        });
                    });
                })
                .show();
    }

    /* ============ 缓存目录：选择器 + 生效 ============ */

    /**
     * 选好一层目录后的入口：在它下面建「AutoTR」子目录当根，
     * 先弹窗说清「会删掉旧目录里的缓存」，确认了才动。
     */
    private void requestOutDir(String picked, String why) {
        if (picked == null) return;
        String p = picked.trim();
        if (!p.startsWith("/")) { toast("要用绝对路径（以 / 开头）"); return; }
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        final String root = ("/".equals(p) ? "" : p) + "/AutoTR";
        final String old = VdCore.OUT_DIR;
        if (root.equals(old)) { toast("已经就是这个目录了\n" + old); return; }
        new AlertDialog.Builder(this)
                .setTitle("恢复默认".equals(why) ? "恢复默认缓存目录？" : "更改缓存目录？")
                .setMessage("新目录：\n" + root
                        + "\n\n会自动在里面建好 AutoTR 文件夹，日志和截图都存进去。"
                        + "\n\n同时会删掉旧目录：\n" + old
                        + "\n里面的全部日志和截图（缓存文件）。"
                        + "\n\n识图模板、刀帐资料随安装包走，设置存在 App 里，都不在旧目录里，不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认更改", (d, w) -> applyOutDir(root, why, old))
                .show();
    }

    /** 真正生效：建新根 → 删旧根里的缓存 → 写配置 → 建 log/ shot/ → 刷新界面 → 打日志 */
    private void applyOutDir(String root, String why, String oldDir) {
        String err = null;
        try {
            java.io.File d = new java.io.File(root);
            if (!d.isDirectory() && !d.mkdirs()) err = "新目录建不出来";
        } catch (Throwable t) {
            err = "新目录用不了：" + t;
        }
        if (err != null) {
            VdService.logS("缓存目录 · " + why + " 失败：" + root + " → " + err);
            toast(err + "\n" + root);
            return;
        }

        /* 删旧根：只在「/storage/emulated/0/」下面、且不是新目录的上级时才删 */
        String del;
        boolean safe = oldDir != null
                && oldDir.startsWith("/storage/emulated/0/")
                && oldDir.length() > "/storage/emulated/0/".length()
                && !oldDir.equals(root) && !root.startsWith(oldDir + "/");
        if (!safe) {
            del = "旧目录不在可删范围，已跳过";
        } else if (core != null) {
            try {
                String r = core.sh("rm -rf \"" + oldDir + "\" && echo DEL_OK");
                del = r.contains("DEL_OK") ? "已删除" : ("删除失败：" + r);
            } catch (Throwable t) {
                del = "删除失败：" + t;
            }
        } else {
            deleteTree(new java.io.File(oldDir));
            del = "已删除";
        }

        getSharedPreferences(PREF, MODE_PRIVATE).edit().putString(KEY_OUT_DIR, root).apply();
        VdCore.initOutDir(this);
        String r = "";
        try {
            if (core != null) {
                r = core.sh("mkdir -p \"" + VdCore.logDir() + "\" \"" + VdCore.shotDir()
                        + "\" && echo OK");
            }
        } catch (Throwable ignored) {}
        if (tvOutDir != null) tvOutDir.setText(VdCore.OUT_DIR);
        refreshSettings();
        VdService.logS("缓存目录 · " + why + " → " + VdCore.OUT_DIR
                + "（旧目录 " + oldDir + " " + del + "；"
                + (r.contains("OK") ? "log/ 与 debug/ 已就绪" : "建目录结果：" + r) + "）");
        toast("缓存目录已改为\n" + VdCore.OUT_DIR);
    }

    /** 没有 shell 权限时用的递归删除 */
    private void deleteTree(java.io.File f) {
        if (f == null || !f.exists()) return;
        try {
            if (f.isDirectory()) {
                java.io.File[] fs = f.listFiles();
                if (fs != null) for (java.io.File c : fs) deleteTree(c);
            }
            f.delete();
        } catch (Throwable ignored) {}
    }

    /** 列子目录：先用文件接口；列不出来再借 shell 列（.开头的隐藏目录不列） */
    private List<String> listSubDirs(String path) {
        List<String> out = new ArrayList<>();
        try {
            java.io.File[] fs = new java.io.File(path).listFiles();
            if (fs != null) {
                for (java.io.File f : fs) {
                    if (f.isDirectory() && !f.getName().startsWith(".")) out.add(f.getName());
                }
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty() && core != null) {
            try {
                String r = core.sh("ls -1p '" + path + "' 2>/dev/null");
                int b = r.indexOf(']');
                String body = b >= 0 ? r.substring(b + 1).trim() : r;
                int e = body.indexOf("| ERR:");
                if (e >= 0) body = body.substring(0, e);
                for (String line : body.split("\n")) {
                    String s = line.trim();
                    if (s.endsWith("/")) out.add(s.substring(0, s.length() - 1));
                }
            } catch (Throwable ignored) {}
        }
        java.util.Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** 选择器里的一行 */
    private TextView dirRowView(String text, boolean strong) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(strong ? C_MAIN_D : C_TEXT);
        t.setPadding(dp(2), dp(11), dp(2), dp(11));
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setBackgroundColor(0x00000000);
        return t;
    }

    /** 目录选择器：点文件夹逐级进入，点「选定此目录」就选当前所在的这层 */
    private void showDirPicker() {
        final String[] cur = {VdCore.OUT_DIR};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), 0);

        final TextView path = new TextView(this);
        path.setTextSize(11);
        path.setTextColor(C_MAIN_D);
        path.setPadding(0, 0, 0, dp(6));
        path.setText(cur[0]);
        box.addView(path);

        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this);
        sc.addView(list);
        box.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(300)));

        TextView note = new TextView(this);
        note.setTextSize(11);
        note.setTextColor(C_SUB);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, dp(8), 0, 0);
        note.setText("点文件夹进入下一层；选好后点「选定此目录」，"
                + "App 会自动在里面建 log/ 和 shot/。");
        box.addView(note);

        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAllViews();
            path.setText(cur[0]);
            final String now = cur[0];

            if (!"/".equals(now)) {
                TextView up = dirRowView("↑  上一级", true);
                up.setOnClickListener(v -> {
                    int i = now.lastIndexOf('/');
                    cur[0] = i <= 0 ? "/" : now.substring(0, i);
                    fill[0].run();
                });
                list.addView(up);
            }

            List<String> subs = listSubDirs(now);
            if (subs.isEmpty()) {
                list.addView(dirRowView("（这层没有子文件夹）", false));
            }
            for (String s : subs) {
                final String name = s;
                TextView row = dirRowView("📁  " + s, false);
                row.setOnClickListener(v -> {
                    cur[0] = "/".equals(now) ? "/" + name : now + "/" + name;
                    fill[0].run();
                });
                list.addView(row);
            }
            sc.post(() -> sc.scrollTo(0, 0));
        };
        fill[0].run();

        new AlertDialog.Builder(this)
                .setTitle("选择缓存目录")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("选定此目录", (d, w) -> requestOutDir(cur[0], "手动更改"))
                .show();
    }

    private TextView btnLogLatest;
    private boolean logAtBottom = true;
    /* 正在刷新日志文本：这期间布局还没落定，算出来的「离底多远」是中间态，
       不要去显示浮标，否则贴在底部的时候每来一条新日志都会闪一下 */
    private boolean logRefreshing = false;

    private void refreshLogText() {
        if (logCards == null) return;
        renderCards();
    }

    /** 按 VdService 里的任务卡片重画面板：运行中的卡展开，跑完的卡只留两行 */
    private void renderCards() {
        if (logCards == null) return;
        if (VdService.CARDS_VER == lastCardsVer) return;
        lastCardsVer = VdService.CARDS_VER;
        int keepY = logScroll == null ? 0 : logScroll.getScrollY();
        logRefreshing = true;
        logCards.removeAllViews();
        java.util.List<VdService.TaskCard> snap = new java.util.ArrayList<>();
        synchronized (VdService.CARDS) { snap.addAll(VdService.CARDS); }
        for (VdService.TaskCard cc : snap) logCards.addView(taskCardView(cc));
        if (logScroll == null) { logRefreshing = false; return; }
        logScroll.post(() -> {
            if (logAtBottom) {
                logScroll.fullScroll(View.FOCUS_DOWN);
                /* 贴底时无条件收掉浮标，不再拿中间态的间距去判断 */
                if (btnLogLatest != null) btnLogLatest.setVisibility(View.GONE);
            } else {
                logScroll.scrollTo(0, keepY);   /* 用户在上翻：原地不动，别拽回底部 */
            }
            logScroll.post(() -> {
                logRefreshing = false;
                if (logAtBottom) {
                    if (btnLogLatest != null) btnLogLatest.setVisibility(View.GONE);
                } else {
                    updateLogJumpBtn();
                }
            });
        });
    }

    /** 一张任务卡：运行中展开列日志，跑完只留两行（任务名 + 完成状态） */
    private View taskCardView(VdService.TaskCard tc) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(tc.done ? Theme.c(0xFFFBF7F8) : Theme.c(0xFFFFFFFF));
        g.setCornerRadius(dp(10));
        g.setStroke(dp(1), tc.done ? C_LINE : C_MAIN);
        box.setBackground(g);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        box.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText(tc.title + (tc.done ? "" : "　·　运行中"));
        title.setTextSize(13);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(tc.done ? C_TEXT : C_MAIN_D);
        box.addView(title);

        if (tc.done) {
            TextView st = new TextView(this);
            st.setText(tc.status);
            st.setTextSize(12);
            st.setTextColor(C_SUB);
            st.setPadding(0, dp(3), 0, 0);
            box.addView(st);
            return box;
        }

        if (tc.live != null && !tc.live.isEmpty()) {
            TextView live = new TextView(this);
            live.setText(tc.live);
            live.setTextSize(12);
            live.setTypeface(null, Typeface.BOLD);
            live.setTextColor(C_MAIN_D);
            live.setPadding(0, dp(4), 0, dp(2));
            box.addView(live);
        }

        /* 紧凑卡（一振刷花）：第三行只显示最新一条动态日志，不滚历史 */
        if (tc.compact) {
            TextView brief = new TextView(this);
            String bt = tc.brief == null || tc.brief.trim().isEmpty() ? "准备中…" : tc.brief;
            brief.setText(bt);
            brief.setTextSize(11);
            brief.setTextColor(C_TEXT);
            brief.setLineSpacing(dp(2), 1f);
            brief.setPadding(0, dp(4), 0, 0);
            box.addView(brief);
            return box;
        }

        StringBuilder sb = new StringBuilder();
        java.util.List<String> lines;
        synchronized (tc.lines) { lines = new java.util.ArrayList<>(tc.lines); }
        int from = Math.max(0, lines.size() - 16);
        for (int i = from; i < lines.size(); i++) {
            if (sb.length() > 0) sb.append("\n");
            sb.append(lines.get(i));
        }
        if (sb.length() == 0) sb.append("刚开始…");
        TextView body = new TextView(this);
        body.setText(sb.toString());
        body.setTextSize(11);
        body.setTextColor(C_TEXT);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(0, dp(4), 0, 0);
        box.addView(body);
        return box;
    }

    /** 右下角「↓ 最新」：下面还有没看的新内容才显示 */
    private void updateLogJumpBtn() {
        if (btnLogLatest == null || logScroll == null) return;
        if (logRefreshing) return;   /* 刷新中间态不算数 */
        View ch = logScroll.getChildAt(0);
        if (ch == null) { btnLogLatest.setVisibility(View.GONE); return; }
        int gap = ch.getBottom() - (logScroll.getHeight() + logScroll.getScrollY());
        btnLogLatest.setVisibility(gap > dp(24) ? View.VISIBLE : View.GONE);
    }

    private void jumpLogLatest() {
        if (logScroll == null) return;
        logAtBottom = true;
        logScroll.post(() -> {
            logScroll.fullScroll(View.FOCUS_DOWN);
            updateLogJumpBtn();
        });
    }

    private long lastLogAt = 0;

    private void appendLog(String line) {
        if (logCards == null) return;
        long now = System.currentTimeMillis();
        if (now - lastLogAt < 400) return;
        lastLogAt = now;
        refreshLogText();
    }

    /* ======================= 页三：设置 ======================= */

    private View pageSettings() {
        ScrollView sv = new ScrollView(this);
        svSettings = sv;
        sv.setBackgroundColor(C_BG);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(18));
        sv.addView(c);

        TextView t = new TextView(this);
        t.setText("设置");
        t.setTextSize(24);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TITLE);
        c.addView(t);

        TextView g1 = new TextView(this);
        g1.setText("存储");
        g1.setTextSize(11);
        g1.setTextColor(C_SUB);
        g1.setPadding(dp(4), dp(16), 0, dp(6));
        c.addView(g1);

        LinearLayout card1 = card();

        /* 缓存目录：左边「标题 + 当前路径」，右边两个按钮靠卡片右侧 */
        LinearLayout dirRow = new LinearLayout(this);
        dirRow.setOrientation(LinearLayout.HORIZONTAL);
        dirRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout dirCol = new LinearLayout(this);
        dirCol.setOrientation(LinearLayout.VERTICAL);
        dirCol.addView(rowTitle("缓存目录"));
        tvOutDir = new TextView(this);
        tvOutDir.setTextSize(11);
        tvOutDir.setTextColor(Theme.c(0xFF787276));
        tvOutDir.setText(VdCore.OUT_DIR);
        tvOutDir.setMaxLines(2);
        tvOutDir.setPadding(0, dp(4), dp(8), 0);
        dirCol.addView(tvOutDir);
        dirRow.addView(dirCol, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout dirActs = new LinearLayout(this);
        dirActs.setOrientation(LinearLayout.HORIZONTAL);
        dirActs.setGravity(Gravity.CENTER_VERTICAL);
        TextView change = miniBtn("更改目录", false);
        change.setOnClickListener(v -> showDirPicker());
        TextView reset = miniBtn("恢复默认", false);
        reset.setOnClickListener(v -> requestOutDir("/storage/emulated/0", "恢复默认"));
        dirActs.addView(change);
        dirActs.addView(reset);
        dirRow.addView(dirActs);
        card1.addView(dirRow);

        TextView dirNote = new TextView(this);
        dirNote.setText("这个目录就是缓存目录：运行日志、出错截图、地图标定、课表图都放这里。"
                + "点「清除缓存」会把整个目录清空，识图模板和设置不放这里、不受影响。");
        dirNote.setTextSize(11);
        dirNote.setTextColor(C_SUB);
        dirNote.setLineSpacing(dp(3), 1f);
        dirNote.setPadding(0, dp(7), 0, 0);
        card1.addView(dirNote);

        card1.addView(divider());

        LinearLayout clearRow = new LinearLayout(this);
        clearRow.setOrientation(LinearLayout.HORIZONTAL);
        clearRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout cl = new LinearLayout(this);
        cl.setOrientation(LinearLayout.VERTICAL);
        TextView ct = new TextView(this);
        ct.setText("清除缓存");
        ct.setTextSize(14);
        ct.setTextColor(C_TEXT);
        tvCache = new TextView(this);
        tvCache.setTextSize(11);
        tvCache.setTextColor(C_SUB);
        tvCache.setText(cacheStatCache);
        tvCache.setPadding(0, dp(3), 0, 0);
        cl.addView(ct);
        cl.addView(tvCache);
        clearRow.addView(cl, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView cbtn = miniBtn("清除", false);
        cbtn.setOnClickListener(v -> confirmClear());
        clearRow.addView(cbtn);
        card1.addView(clearRow);

        card1.addView(divider());

        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout al = new LinearLayout(this);
        al.setOrientation(LinearLayout.VERTICAL);
        TextView at = new TextView(this);
        at.setText("自动清理");
        at.setTextSize(14);
        at.setTextColor(C_TEXT);
        tvAutoCleanSub = new TextView(this);
        tvAutoCleanSub.setTextSize(11);
        tvAutoCleanSub.setTextColor(C_SUB);
        tvAutoCleanSub.setPadding(0, dp(3), 0, 0);
        al.addView(at);
        al.addView(tvAutoCleanSub);
        autoRow.addView(al, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        /* 「保存调试取证」：所有调试产物都在 AutoTR/debug/ 下，一个目录打包就能发人排查 */
        LinearLayout dbgRow = new LinearLayout(this);
        dbgRow.setOrientation(LinearLayout.HORIZONTAL);
        dbgRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout dl = new LinearLayout(this);
        dl.setOrientation(LinearLayout.VERTICAL);
        TextView dt = new TextView(this);
        dt.setText("保存调试取证");
        dt.setTextSize(14);
        dt.setTextColor(C_TEXT);
        TextView dsub = new TextView(this);
        dsub.setTextSize(11);
        dsub.setTextColor(C_SUB);
        dsub.setText("仅开发者排查用，普通使用不需要开。开启后逐屏截图与识别明细"
                + "\n写到 AutoTR/debug/ 一个目录里（一次刷新一个文件夹，只留最近 3 次）；"
                + "\n关闭时不写任何调试文件，日志照写、挂机流程不受影响");
        dsub.setPadding(0, dp(3), 0, 0);
        dl.addView(dt);
        dl.addView(dsub);
        dbgRow.addView(dl, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch swDbg = themeSwitch();
        swDbg.setChecked(getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_DBG, false));
        swDbg.setOnCheckedChangeListener((v, on) -> {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_DBG, on).apply();
            VdCore.DBG_ON = on;
            VdService.logS(on ? "调试取证已开（开发者排查用）→ " + VdCore.shotDir() + "/"
                    : "调试取证已关（默认），不再往 debug/ 写文件");
            toast(on ? "已开启调试取证（仅排查用）：AutoTR/debug/" : "已关闭调试取证，不再写调试文件");
        });
        VdCore.DBG_ON = swDbg.isChecked();
        dbgRow.addView(swDbg);
        card1.addView(dbgRow);
        card1.addView(divider());

        swAutoClean = themeSwitch();
        swAutoClean.setChecked(getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_AUTO_CLEAN, true));
        swAutoClean.setOnCheckedChangeListener((v, on) -> {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CLEAN, on).apply();
            refreshAutoCleanSub();
        });
        autoRow.addView(swAutoClean);
        card1.addView(autoRow);

        card1.addView(divider());

        LinearLayout mapRow = new LinearLayout(this);
        mapRow.setOrientation(LinearLayout.HORIZONTAL);
        mapRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ml = new LinearLayout(this);
        ml.setOrientation(LinearLayout.VERTICAL);
        TextView mt = new TextView(this);
        mt.setText("保存地图标定图");
        mt.setTextSize(14);
        mt.setTextColor(C_TEXT);
        TextView msub = new TextView(this);
        msub.setTextSize(11);
        msub.setTextColor(C_SUB);
        msub.setText("maps/ 里只留最近 12 组，方便查计点问题；关掉就不存");
        msub.setPadding(0, dp(3), 0, 0);
        ml.addView(mt);
        ml.addView(msub);
        mapRow.addView(ml, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch swMap = themeSwitch();
        swMap.setChecked(getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_MAP_DUMP, true));
        swMap.setOnCheckedChangeListener((v, on) -> {
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY_MAP_DUMP, on).apply();
            toast(on ? "会存标定图（最多 12 组）" : "不再存标定图");
        });
        mapRow.addView(swMap);
        card1.addView(mapRow);
        c.addView(card1);

        /* ===== 提醒：到点弹通知的开关 =====
           原来这套开关做在「实时状态」页里，那页并进「本丸内務 · 状况」之后搬到这里，
           单独一张卡、标题就叫「提醒」：总开关一行，下面四类各一行 */
        TextView gRem = new TextView(this);
        gRem.setText("通知");
        gRem.setTextSize(11);
        gRem.setTextColor(C_SUB);
        gRem.setPadding(dp(4), dp(16), 0, dp(6));
        c.addView(gRem);

        LinearLayout cardRem = card();
        final SharedPreferences rsp = getSharedPreferences(PREF, MODE_PRIVATE);
        /* 折叠状态只在本次开着的这段时间里记：退出软件再进来一律回到收起，
           所以不走存盘，也不读写 rt.rem.open */
        final boolean remOpen = remFoldOpen;

        final String[] remLabels = {"遠征帰還", "内番完成", "鍛刀完成", "手入完成"};
        final String[] remKeys = {Realtime.K_REM_TEAM, Realtime.K_REM_NAIBAN,
                Realtime.K_REM_FORGE, Realtime.K_REM_HEAL};
        final boolean[] remDefs = {true, true, true, false};
        final android.widget.Switch[] remSubs = new android.widget.Switch[4];

        /* 第一行：到点提醒 + 总开关（跟原来那张一模一样：只有一行，不加说明文字） */
        LinearLayout remMain = new LinearLayout(this);
        remMain.setOrientation(LinearLayout.HORIZONTAL);
        remMain.setGravity(Gravity.CENTER_VERTICAL);
        TextView remT = new TextView(this);
        android.text.SpannableString remTs =
                new android.text.SpannableString("状况到点通知（总开关）");
        /* 主字跟「主题模式」同档（15sp 粗、标题色），只有括号里的「（总开关）」
           收一号并转灰，当注释读 */
        remTs.setSpan(new android.text.style.RelativeSizeSpan(12f / 15f), 6, 11,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        remTs.setSpan(new android.text.style.ForegroundColorSpan(C_SUB), 6, 11,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        remT.setText(remTs);
        remT.setTextSize(15);
        remT.setTypeface(null, Typeface.BOLD);
        remT.setTextColor(C_TITLE);
        remT.setPadding(0, 0, 0, dp(2));
        remMain.addView(remT, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final android.widget.Switch swRem = themeSwitch();
        swRem.setChecked(rsp.getBoolean(Realtime.K_REM_ON, true));
        swRem.setOnCheckedChangeListener((v, on) -> {
            rsp.edit().putBoolean(Realtime.K_REM_ON, on).apply();
            for (int i2 = 0; i2 < 4; i2++) {
                if (remSubs[i2] != null) {
                    remSubs[i2].setEnabled(on);
                    remSubs[i2].setAlpha(on ? 1f : 0.45f);
                }
            }
            if (on) {
                askNotifyPermission();
            } else {
                try { Realtime.cancelAll(this); } catch (Throwable ignored) {}
            }
        });
        remMain.addView(swRem);
        cardRem.addView(remMain);

        /* 折叠行：平时收起，只露总开关；点一下显示四类子开关（跟原来同一套存盘键） */
        final LinearLayout remBox = new LinearLayout(this);
        remBox.setOrientation(LinearLayout.VERTICAL);
        remBox.setVisibility(remOpen ? View.VISIBLE : View.GONE);

        final TextView remFold = new TextView(this);
        remFold.setText(remOpen ? "收起全部通知内容 \u2303" : "显示全部通知内容 \u2304");
        remFold.setTextSize(12);
        remFold.setTextColor(C_SUB);
        remFold.setGravity(Gravity.CENTER);
        remFold.setPadding(0, dp(9), 0, dp(9));
        remFold.setOnClickListener(v -> {
            boolean open = remBox.getVisibility() != View.VISIBLE;
            remBox.setVisibility(open ? View.VISIBLE : View.GONE);
            remFold.setText(open ? "收起全部通知内容 \u2303" : "显示全部通知内容 \u2304");
            remFoldOpen = open;
        });
        cardRem.addView(remFold);

        boolean remOn0 = rsp.getBoolean(Realtime.K_REM_ON, true);
        /* 展开后一排两个开关：远征归还 / 内番完成，第二行 鍛刀完成 / 手入完成 */
        LinearLayout rowA = null;
        for (int i2 = 0; i2 < 4; i2++) {
            if (i2 % 2 == 0) {
                rowA = new LinearLayout(this);
                rowA.setOrientation(LinearLayout.HORIZONTAL);
                rowA.setGravity(Gravity.CENTER_VERTICAL);
                if (i2 > 0) rowA.setPadding(0, dp(4), 0, 0);
                remBox.addView(rowA);
            }
            LinearLayout half = new LinearLayout(this);
            half.setOrientation(LinearLayout.HORIZONTAL);
            half.setGravity(Gravity.CENTER_VERTICAL);
            TextView lb = new TextView(this);
            lb.setText(remLabels[i2]);
            lb.setTextSize(14);
            lb.setTextColor(C_TEXT);
            lb.setSingleLine(true);
            half.addView(lb, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            final String key = remKeys[i2];
            final android.widget.Switch sw = themeSwitch();
            sw.setChecked(rsp.getBoolean(key, remDefs[i2]));
            sw.setEnabled(remOn0);
            sw.setAlpha(remOn0 ? 1f : 0.45f);
            sw.setOnCheckedChangeListener((v, on) -> rsp.edit().putBoolean(key, on).apply());
            remSubs[i2] = sw;
            half.addView(sw);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i2 % 2 == 1) hlp.leftMargin = dp(12);
            rowA.addView(half, hlp);
        }
        cardRem.addView(remBox);

        /* 跟卡里其它行同一条分隔线：任务完成提醒是另一类提醒，不塞进折叠区，
           也不受上面那颗总开关管 */
        cardRem.addView(divider());
        LinearLayout remTaskRow = new LinearLayout(this);
        remTaskRow.setOrientation(LinearLayout.HORIZONTAL);
        remTaskRow.setGravity(Gravity.CENTER_VERTICAL);
        remTaskRow.setPadding(0, dp(4), 0, dp(2));
        /* 跟上面「状况到点提醒」那颗同一档：15sp 粗、标题色 */
        TextView remTaskT = rowTitle("任务完成通知");
        remTaskRow.addView(remTaskT, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final android.widget.Switch swTaskRem = themeSwitch();
        swTaskRem.setChecked(rsp.getBoolean(Realtime.K_REM_TASK, true));
        swTaskRem.setOnCheckedChangeListener((v, on) -> {
            rsp.edit().putBoolean(Realtime.K_REM_TASK, on).apply();
            if (on) askNotifyPermission();
        });
        remTaskRow.addView(swTaskRem);
        cardRem.addView(remTaskRow);
        c.addView(cardRem);

        /* ===== 外观：主题模式（跟随系统 / 浅色 / 深色）=====
           只换界面配色，跑图流程与取色判定一点都不碰 */
        TextView g3 = new TextView(this);
        g3.setText("外观");
        g3.setTextSize(11);
        g3.setTextColor(C_SUB);
        g3.setPadding(dp(4), dp(16), 0, dp(6));
        c.addView(g3);

        LinearLayout card3 = card();
        LinearLayout thRow = new LinearLayout(this);
        thRow.setOrientation(LinearLayout.HORIZONTAL);
        thRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView thT = rowTitle("主题模式");
        thRow.addView(thT, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card3.addView(thRow);
        card3.addView(themeSeg());
        c.addView(card3);

        /* ===== 运行：与「外观」平级的独立分组 =====
           分组标题就叫「运行」，卡内不再重复这两个字；
           卡里只有一行「后台模式」，字号跟原来的分组/卡头同一档 15sp 粗体，右边一颗总开关；
           只有开关本身能切，点文字不动它 */
        TextView g4 = new TextView(this);
        g4.setText("运行");
        g4.setTextSize(11);
        g4.setTextColor(C_SUB);
        g4.setPadding(dp(4), dp(16), 0, dp(6));
        c.addView(g4);

        LinearLayout card4 = card();
        LinearLayout bgRow = new LinearLayout(this);
        bgRow.setOrientation(LinearLayout.HORIZONTAL);
        bgRow.setGravity(Gravity.CENTER_VERTICAL);
        bgRow.setPadding(0, dp(2), 0, 0);
        TextView bgT = rowTitle("后台模式");
        bgRow.addView(bgT, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final SharedPreferences spBg = getSharedPreferences(PREF, MODE_PRIVATE);
        final Switch bgSw = themeSwitch();
        bgSw.setChecked(spBg.getBoolean(KEY_BG_MODE, true));
        bgSw.setOnCheckedChangeListener((v, checked) -> {
            spBg.edit().putBoolean(KEY_BG_MODE, checked).apply();
            if (checked) {
                VdService.logS("后台模式开启：允许切到后台、允许熄屏继续跑");
            } else {
                VdService.exitBlackoutS(getApplicationContext());
                if (Pilot.running) {
                    Pilot.stop();
                    VdService.logS("后台模式关闭：已立即停止当前任务");
                }
                VdService.logS("后台模式关闭：只允许前台跑，切走或熄屏即停任务");
            }
        });
        bgRow.addView(bgSw);
        card4.addView(bgRow);

        TextView bgD = new TextView(this);
        bgD.setText("开着＝切到后台、熄屏也能继续跑\n关掉＝只允许前台，切走或熄屏立刻停");   /* 两个状态各占一行，不挤在一句里 */
        bgD.setTextSize(11);
        bgD.setTextColor(C_SUB);
        bgD.setLineSpacing(dp(2), 1f);
        bgD.setPadding(0, dp(4), 0, 0);
        card4.addView(bgD);

        c.addView(card4);

        TextView g2 = new TextView(this);
        g2.setText("关于");
        g2.setTextSize(11);
        g2.setTextColor(C_SUB);
        g2.setPadding(dp(4), dp(16), 0, dp(6));
        c.addView(g2);

        LinearLayout card2 = card();
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        kvRow(card2, "APP 版本", ver, true);
        card2.addView(divider());
        /* 仓库地址：点一下用浏览器打开，长按复制（原来这里多画了一条分隔线） */
        TextView repoV = kvRow(card2, "仓库地址", "github.com/YUZEcool/AutoTR", true);
        repoV.setTextColor(C_MAIN_D);
        repoV.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/YUZEcool/AutoTR")));
            } catch (Throwable tt) {
                Toast.makeText(this, "没有可用浏览器打开", Toast.LENGTH_SHORT).show();
            }
        });
        repoV.setOnLongClickListener(v -> {
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "AutoTR", "https://github.com/YUZEcool/AutoTR"));
                Toast.makeText(this, "仓库地址已复制", Toast.LENGTH_SHORT).show();
            } catch (Throwable tt) {
                Toast.makeText(this, "复制失败", Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        card2.addView(divider());
        kvRow(card2, "识图资源库", "19 个模板", true);
        c.addView(card2);

        return sv;
    }

    /** 一排三段：跟随系统 / 浅色 / 深色（选中那段是主色胶囊 + 反色字） */
    private View themeSeg() {
        final String[] TN = {"跟随系统", "浅色", "深色"};
        final int cur = Theme.mode;

        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        int pad = dp(3);
        track.setPadding(pad, pad, pad, pad);
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(22));
        tg.setColor(C_TRACK);
        track.setBackground(tg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(10), 0, 0);
        track.setLayoutParams(tlp);

        final TextView[] seg = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView v = new TextView(this);
            v.setText(TN[i]);
            v.setTextSize(13);
            v.setGravity(Gravity.CENTER);
            v.setPadding(0, dp(9), 0, dp(9));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) vlp.setMargins(pad, 0, 0, 0);
            v.setLayoutParams(vlp);
            v.setOnClickListener(x -> pickTheme(idx));
            seg[i] = v;
            track.addView(v);
        }
        paintThemeSeg(seg, cur);
        return track;
    }

    private void paintThemeSeg(TextView[] seg, int cur) {
        if (seg == null) return;
        for (int i = 0; i < seg.length; i++) {
            boolean on = i == cur;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(18));
            g.setColor(on ? C_MAIN : 0x00000000);
            seg[i].setBackground(g);
            seg[i].setTextColor(on ? Theme.onPrimary() : C_TEXT);
            seg[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    /** 重建界面之前先把当前位置（页签 + 滚动）全部记下来 */
    private void rememberScroll() {
        PEND_SCROLL[0] = svHome == null ? -1 : svHome.getScrollY();
        PEND_SCROLL[1] = logScroll == null ? -1 : logScroll.getScrollY();
        PEND_SCROLL[2] = svSettings == null ? -1 : svSettings.getScrollY();
    }

    /**
     * 就地换色：不重建 Activity（recreate 会出来两个窗口叠一下、闪）。
     * 只在同一个窗口里按新色板重搭一遍界面，重建前记下页签与滚动位置。
     */
    private void applyThemeInPlace() {
        rememberScroll();

        /* 资料页开着的时候换主题：旧容器会跟着旧界面一起被丢掉，所以先记住地址、销毁旧 WebView，
           重建后按原地址重新打开。这样切主题时是「原地重画」，不会闪回入口页，也不会点了没反应 */
        boolean guideWasOpen = guideOverlay != null && guideOverlay.getVisibility() == View.VISIBLE;
        final String gUrl = guideCurUrl, gTitle = guideCurTitle;
        if (guideWeb != null) {
            try { guideWeb.destroy(); } catch (Throwable ignored) {}
            guideWeb = null;
        }
        guideOverlay = null;
        guideTitleTv = null;
        lastGuideTv = null;
        guideScrollHost = null;

        Theme.load(this);
        usePalette();
        paintSystemBars();

        navPages.clear();
        navIcons.clear();
        navLabels.clear();
        View newRoot = buildUi();
        setContentView(newRoot);       /* 同一个窗口换内容，不会叠出两个设置页 */
        try { attachPreview(); } catch (Throwable ignored) {}
        if (ivPreview != null) ivPreview.post(this::attachPreview);
        try { refreshRuntime(); } catch (Throwable ignored) {}
        try { refreshSettings(); } catch (Throwable ignored) {}
        try { refreshLogText(); } catch (Throwable ignored) {}
        if (guideWasOpen && gUrl != null && !gUrl.isEmpty()) {
            openGuide(gUrl, gTitle);
        }
    }

    private void pickTheme(int mode) {
        if (mode == Theme.mode) return;
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
                .putInt(Theme.KEY, mode).apply();
        VdService.logS("外观：主题模式改成 " + new String[]{"跟随系统", "浅色", "深色"}[mode]
                + "（只换界面配色，不影响任务）");
        applyThemeInPlace();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        /* 选了「跟随系统」时，系统深浅一变就立刻跟着换（不用重开 App） */
        if (Theme.mode == Theme.FOLLOW) {
            boolean was = Theme.dark;
            Theme.load(this);
            if (Theme.dark != was) applyThemeInPlace();
        }
    }

    private void refreshSettings() {
        if (tvOutDir != null) tvOutDir.setText(VdCore.OUT_DIR);
        refreshAutoCleanSub();
        if (tvCache == null) return;
        /* 文字用缓存值直接顶上，等新结果回来只有在真的变了才改（不然换主题时会闪一下） */
        tvCache.setText(cacheStatCache);
        if (core == null || cacheStatBusy) return;
        cacheStatBusy = true;
        new Thread(() -> {
            String st;
            try { st = core.cacheStat(); } catch (Throwable t) { st = "—"; }
            final String fs = (st == null || st.isEmpty() || st.equals("—")) ? "占用 —" : "占用 " + st;
            ui.post(() -> {
                cacheStatBusy = false;
                if (!fs.isEmpty() && !fs.equals(cacheStatCache)) {
                    cacheStatCache = fs;
                    if (tvCache != null) tvCache.setText(fs);
                }
            });
        }, "cache-stat").start();
    }

    private void refreshAutoCleanSub() {
        if (tvAutoCleanSub == null) return;
        long last = getSharedPreferences(PREF, MODE_PRIVATE).getLong(KEY_LAST_CLEAN, 0);
        String days = last <= 0 ? "还没清过" :
                ("上次清理 " + ((System.currentTimeMillis() - last) / (24L * 3600 * 1000)) + " 天前");
        tvAutoCleanSub.setText("每 7 天清一次，只清日志和截图 · " + days);
    }

    /* ======================= 开始 / 停止 ======================= */

    private void togglePilot() {
        VdService.logS("点了按钮：当前 running=" + Pilot.running + "、starting=" + starting
                + " → " + ((Pilot.running || starting) ? "按停止处理" : "按开始处理"));
        /* 运行中、或还在启动过程中，都算「可以停」：点一下立刻停 */
        if (Pilot.running || starting) {
            boolean wasRunning = Pilot.running;
            Pilot.stop();
            starting = false;
            VdService.logS(wasRunning ? "已点停止：驾驶循环停止中" : "已取消启动：启动过程作废");
            paintChip("已停止", C_BAD);
            paintStartBtn();
            if (wasRunning && getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(Q_KILL_ON_END, true)) {
                runBg(() -> {
                    try {
                        if (core == null) core = VdService.init(this);
                        VdService.logS("任务结束：按设置关闭游戏 → "
                                + VdCore.oneLine(core.sh("am force-stop " + VdCore.GAME_PKG)));
                    } catch (Throwable t) {
                        VdService.logS("关闭游戏失败：" + t);
                    }
                });
            }
            return;
        }

        /* 点开始：立刻把按钮切成「停止任务」，不等游戏拉起和模板加载 */
        starting = true;
        everStarted = true;
        paintChip("启动中", C_WARN);
        paintStartBtn();
        ui.post(() -> switchMain(3));   /* 自动跳到日志页，能直接看运行情况 */
        VdService.logS("开始任务：按钮已切到「停止任务」（加载中也能点它取消）");

        runBg(() -> {
            try {
                if (core == null) core = VdService.init(this);
                if (!starting) { VdService.logS("启动被取消，退出"); return; }
                if (!core.shizukuReady()) {
                    VdService.logS("开始任务失败：Shizuku 没授权 → 首页「Shizuku」那行去授权");
                    toast("Shizuku 没授权，去首页「Shizuku」那行授权");
                    starting = false;
                    ui.post(() -> { paintChip("已停止", C_BAD); paintStartBtn(); });
                    return;
                }
                if (!core.readyForTask()) {
                    if (core.getDisplayId() >= 0) {
                        VdService.logS("开始任务：虚拟屏还在但宿主已失效（点了不会有反应）→ 重建屏与宿主");
                    } else {
                        VdService.logS("开始任务：先建虚拟屏");
                    }
                    if (!core.createDisplay()) {
                        starting = false;
                        ui.post(() -> { paintChip("已停止", C_BAD); paintStartBtn(); });
                        return;
                    }
                }
                if (!starting) { VdService.logS("启动被取消（建屏后），退出"); return; }
                /* 唤醒按「启动游戏」「登录本丸」二选一执行：
                   启动 = 把游戏拉起来；登录 = 再一路推到本丸。两个都不勾就完全不动游戏。 */
                boolean doLaunch = wakeNeedsLaunch();
                boolean doLogin = isWakeLogin(this);
                Pilot.BOOT_PUSH = isWakeOn(this) && doLogin;
                /* 每次开跑先把上一场的任务卡片清掉 */
                VdService.cardsReset();
                if (doLaunch) {
                    if (getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(Q_MUTE_LAUNCH, true)) {
                        ui.post(() -> muteMusic("任务启动"));
                    } else {
                        VdService.logS("任务启动：「启动时关闭游戏声音」未勾选 → 不静音");
                    }
                    VdService.logS("唤醒：唤醒方式 = " + (doLogin ? "登录本丸" : "启动游戏")
                            + (doLogin ? " → 打开游戏并推进到本丸主界面" : " → 打开游戏，之后不做任何点击"));
                    if (!doLogin) {
                        /* 只「启动游戏」：卡的第一行固定「开始唤醒 · 启动游戏」，第二行只写结果 */
                        VdService.cardOpen("wake", "开始唤醒 · 启动游戏");
                        VdService.notifySub("正在拉起游戏…");
                    }
                    boolean launched = core.launchGame();
                    if (!doLogin) VdService.cardDone("wake", launched ? "启动完成" : "启动失败：没能拉起游戏");
                } else {
                    VdService.logS("唤醒未勾选：不碰游戏，按当前虚拟屏画面直接开始");
                }
                List<Matcher.Tpl> ts = Matcher.loadAll(this, VdService::logS);
                if (!starting) { VdService.logS("启动被取消（模板加载后），退出"); return; }
                /* 自己也保活：有的系统会把整个 App 冻结，表现就是脚本停住、切回软件才继续。
                   这里把本 App 设成 active 桶、允许任意后台、解除 inactive，专门对抗这种冻结。 */
                VdService.logS("自身保活：active桶 "
                        + VdCore.oneLine(core.sh("am set-standby-bucket com.touken.vdtest active"))
                        + "，任意后台 "
                        + VdCore.oneLine(core.sh("cmd appops set com.touken.vdtest RUN_ANY_IN_BACKGROUND allow"))
                        + "，解冻 "
                        + VdCore.oneLine(core.sh("am set-inactive com.touken.vdtest false")));
                Pilot.start(core, getApplicationContext(), ts, VdService::logS);
                starting = false;
                ui.post(() -> { paintStartBtn(); refreshRuntime(); });
            } catch (Throwable t) {
                VdService.logS("开始任务出错：" + t);
                starting = false;
                ui.post(() -> { paintChip("已停止", C_BAD); paintStartBtn(); });
            }
        });
    }

    /** 按钮外观：运行中或正在启动显示「停止任务」（灰底红字），否则「开始任务」（粉底白字） */
    private void paintStartBtn() {
        if (btnStart == null) return;
        boolean active = Pilot.running || starting;
        int want = active ? 1 : 0;
        if (btnStartState != want) {
            btnStartState = want;
            if (active) {
                btnStart.setText("停止任务");
                btnStart.setTextColor(C_BAD);
                btnStart.setBackground(new SoftButton(Theme.c(0xFFE7E1E3), dp(13)));
            } else {
                btnStart.setText("开始任务");
                btnStart.setTextColor(Theme.onPrimary());
                btnStart.setBackground(new SoftButton(C_MAIN, dp(13)));
            }
            btnStart.setPressed(false);
            /* 不强制归零 translationY：抬手回弹动画正在跑，硬归零会「闪一下」。
               位移只由 bindPressMotion 管，回弹结束自然回到 0 */
            btnStart.setTranslationZ(dp(2));
        }
        btnStart.setEnabled(true);
        paintParamLock();
    }

    /** 按下反馈：手指按下时整体下沉 1dp、落影收没；抬手/取消时 160ms 回弹。
        只负责位移，绝不碰 pressed：抬手时若清掉 pressed，View 会判定这次不是点击，
        performClick 不执行，表现就是「有动画但点了没反应」。pressed 交给系统自己管 */
    private void bindPressMotion(final Button b) {
        b.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.animate().translationY(dp(1)).setDuration(90).start();
                    v.setTranslationZ(0f);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate().translationY(0f).setDuration(160).start();
                    v.setTranslationZ(dp(2));
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /** 这一页有没有「启动时读一次」的任务参数：有参数的页运行中一律锁，不能一页锁一页能改 */
    private boolean hasParams(int idx) {
        /* 一视同仁：任务列表里每一页都套锁，别让人点了某页发现「这里居然能改」 */
        return idx != 6;
    }

    /** 运行中把参数页盖上，停止后自动揭开 */
    private void paintParamLock() {
        boolean locked = Pilot.running || starting;
        for (View v : lockVeils) if (v != null) v.setVisibility(locked ? View.VISIBLE : View.GONE);
    }

    private void paintChip(String text, int color) {
        if (tvChip == null) return;
        tvChip.setText(text);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xCC000000);
        g.setCornerRadius(dp(14));
        tvChip.setBackground(g);
        tvChip.setCompoundDrawablesWithIntrinsicBounds(dot(color), null, null, null);
        tvChip.setCompoundDrawablePadding(dp(6));
    }

    private android.graphics.drawable.Drawable dot(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setSize(dp(8), dp(8));
        return g;
    }

    /* ======================= 刷新循环 ======================= */

    private void tick() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                try { refreshRuntime(); } catch (Throwable ignored) {}
                /* 卡片每秒对一次，Pilot 那边改了就直接重画（不靠日志行触发） */
                if (VdService.CARDS_VER != lastCardsVer) { try { refreshLogText(); } catch (Throwable ignored) {} }
                ui.postDelayed(this, 800);
            }
        }, 300);
    }

    /** 任意控件的短促回弹：缩一下再弹回，用于按钮点击反馈 */
    private void pulseView(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.setAlpha(0.7f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    /** 本次打开 App 后是否真正点过「开始任务」，没点过就显示「待机中」而不是「已停止」 */
    private boolean everStarted = false;

    private void refreshRuntime() {
        boolean active = Pilot.running || starting;
        /* 开始/停止切换不再做任何缩放弹动：上一次的「抖两下」就是这里和 togglePilot
           各自弹了一次，同一帧里被取消重放，看上去缩了两下 */
        lastRunning = active;
        if (Pilot.running) paintChip("运行中", C_OK);
        else if (starting) paintChip("启动中", C_WARN);
        else if (everStarted) paintChip("已停止", C_BAD);
        else paintChip("待机中", C_IDLE);   /* 还没开始过任务，不该说已停止 */
        paintStartBtn();
        refreshHome();
    }

    /* ======================= 小工具 ======================= */

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = dp(14);
        c.setPadding(p, p, p, p);
        GradientDrawable g = new GradientDrawable();
        g.setColor(C_CARD);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        c.setLayoutParams(lp);
        return c;
    }

    private TextView rowTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(C_TITLE);
        t.setPadding(0, 0, 0, dp(2));
        return t;
    }

    private TextView kvRow(LinearLayout parent, String k, String v) {
        return kvRow(parent, k, v, false);
    }

    /** big=true：字号跟设置页「缓存目录」那一行对齐（标题 15 加粗深色、值 11 浅灰） */
    private TextView kvRow(LinearLayout parent, String k, String v, boolean big) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(8), 0, dp(8));

        TextView kl = new TextView(this);
        kl.setText(k);
        kl.setTextSize(big ? 15 : 13);
        kl.setTypeface(null, big ? Typeface.BOLD : Typeface.NORMAL);
        kl.setTextColor(big ? C_TITLE : C_TEXT);
        r.addView(kl, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView vl = new TextView(this);
        vl.setText(v);
        vl.setTextSize(big ? 11 : 12);
        vl.setTextColor(big ? Theme.c(0xFF787276) : C_SUB);
        r.addView(vl);
        parent.addView(r);
        return vl;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(2), 0, dp(2));
        v.setLayoutParams(lp);
        return v;
    }


    /* ======================= 资料查询：App 内嵌资料页 ======================= */


    /* ======================= 本期课表（官方月表图） ======================= */

    /*
     * 做法：每天去萌百「刀剑乱舞/活动」页里把「日服时间表」那张官方月表图取下来，存成本地一张图；
     * 有新的月份就替换掉旧的，永远只留一张（AutoTR/guide/keihyo.jpg）。
     * 只读页面里公开的图片地址，不碰跑图流程、不改任何跑图参数。
     */

    /* 课表图放缓存目录（跟着缓存一起清、月份更新就地覆盖）；靠 .nomedia 挡住相册 */
    private File keihyoDir() {
        File d = new File(VdCore.OUT_DIR, "guide");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 确认缓存目录根上有 .nomedia：写图前先补，避免这一下把图漏进相册 */
    private void ensureNoMedia() {
        try {
            File root = new File(VdCore.OUT_DIR);
            if (!root.exists()) root.mkdirs();
            File nm = new File(root, ".nomedia");
            if (!nm.exists()) new java.io.FileOutputStream(nm).close();
        } catch (Throwable ignored) {}
    }

    /** 0.413 那一版把课表图挪进过应用私有目录，这里清掉那份残留，免得占空间 */
    private void purgeLegacyKeihyo() {
        String[] olds = {new File(new File(getFilesDir(), "guide"), "keihyo.jpg").getAbsolutePath(),
                new File(new File(getFilesDir(), "guide"), "keihyo.tmp").getAbsolutePath()};
        for (String p : olds) {
            try { new File(p).delete(); } catch (Throwable ignored) {}
        }
    }

    private File keihyoFile() { return new File(keihyoDir(), "keihyo.jpg"); }

    private File keihyoMeta() { return new File(keihyoDir(), "keihyo.txt"); }

    /** meta 第一行是「年-月」，第二行是抓取日期 yyyyMMdd */
    private String[] readKeihyoMeta() {
        try {
            if (!keihyoMeta().exists()) return new String[]{"", ""};
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(keihyoMeta())));
            String a = r.readLine(), b = r.readLine();
            r.close();
            return new String[]{a == null ? "" : a.trim(), b == null ? "" : b.trim()};
        } catch (Throwable ignored) {
            return new String[]{"", ""};
        }
    }

    private String todayKey() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    /** 今天有没有抓过：没抓过就静默更新一次，App 一打开就自动做 */
    private void ensureKeihyoDaily() {
        String[] meta = readKeihyoMeta();
        if (meta[1].equals(todayKey()) && keihyoFile().exists()) return;
        fetchKeihyo(false);
    }

    /** 纯年月，形如「2027年1月」；还没抓到图时返回空串 */
    private String keihyoMonth() {
        String ym = readKeihyoMeta()[0];
        if (!ym.contains("-")) return "";
        String[] p = ym.split("-");
        try {
            return p[0] + "年" + Integer.parseInt(p[1]) + "月";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 入口左侧标题：固定「最新课表」，不跟月份变 */
    private String keihyoTitle() {
        return "最新课表";
    }

    /** 入口右侧说明：年月 +（自动更新） */
    private String keihyoLabel() {
        String m = keihyoMonth();
        return (m.isEmpty() ? "最新课表" : m) + "（自动更新）";
    }

    /** 抓到新月份后，把入口那一行的文字同步换掉 */
    private void refreshKeihyoRow() {
        try { if (guideHotTitleTv != null) guideHotTitleTv.setText(keihyoTitle()); } catch (Throwable ignored) {}
        try { if (guideHotNoteTv != null) guideHotNoteTv.setText(keihyoLabel()); } catch (Throwable ignored) {}
    }

    private void openSchedule() {
        if (keihyoFile().exists() && readKeihyoMeta()[1].equals(todayKey())) {
            showScheduleImage();
        } else {
            fetchKeihyo(true);
        }
    }

    /** 抓一次：解析页面里最新月份的日服月表，下载原图并替换旧文件 */
    private void fetchKeihyo(final boolean openAfter) {
        if (keihyoBusy) {
            if (openAfter) showScheduleImage();
            return;
        }
        keihyoBusy = true;
        if (openAfter) toast("正在更新最新课表…");
        new Thread(() -> {
            boolean ok = false;
            String ym = "";
            ensureNoMedia();      /* 落图之前先把相册开关按住 */
            try {
                String html = httpGetText(GUIDE_SCHEDULE_PAGE);
                String[] hit = parseLatestSchedule(html);
                if (hit != null) {
                    ym = hit[0];
                    File f = keihyoFile();
                    String cur = readKeihyoMeta()[0];
                    if (cur.equals(ym) && f.exists()) {
                        ok = true;                       /* 已经是最新那张，不用重下 */
                    } else {
                        File tmp = new File(keihyoDir(), "keihyo.tmp");
                        if (httpDownload(hit[1], tmp)) {
                            if (f.exists()) f.delete();  /* 旧图先删，再换新的：始终只留一张 */
                            ok = tmp.renameTo(f);
                        }
                    }
                    if (ok) {
                        try {
                            java.io.FileOutputStream w = new java.io.FileOutputStream(keihyoMeta());
                            w.write((ym + "\n" + todayKey() + "\n").getBytes("UTF-8"));
                            w.close();
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable e) {
                VdService.logS("课表抓取失败：" + e);
            }
            keihyoBusy = false;
            final boolean okf = ok;
            final String ymf = ym;
            runOnUiThread(() -> {
                if (openAfter) {
                    if (okf) showScheduleImage();
                    else if (keihyoFile().exists()) {
                        toast("这次没更新成功，先看上次那张");
                        showScheduleImage();
                    } else {
                        toast("课表没抓到，检查一下网络再点刷新");
                    }
                } else if (okf) {
                    VdService.logS("最新课表已更新：" + ymf);
                    refreshKeihyoRow();
                }
            });
        }).start();
    }

    /** 从页面 HTML 里挑出「日服」最新一个月那张课的图片地址 */
    private String[] parseLatestSchedule(String html) {
        String bestYm = null, bestUrl = null;
        int best = -1;
        java.util.regex.Matcher m = P_IMG_SRC.matcher(html);
        while (m.find()) {
            String src = m.group(1);
            if (src.startsWith("//")) src = "https:" + src;
            else if (src.startsWith("/")) src = "https://mzh.moegirl.org.cn" + src;
            String dec = src;
            try { dec = Uri.decode(src); } catch (Throwable ignored) {}
            java.util.regex.Matcher nm = P_SCHED_NAME.matcher(dec);
            if (!nm.find()) continue;
            if (dec.contains("简中服")) continue;          /* 只看日服 */
            int y, mo;
            try {
                y = Integer.parseInt(nm.group(1));
                mo = Integer.parseInt(nm.group(2));
            } catch (Throwable ignored) {
                continue;
            }
            int key = y * 100 + mo;
            String orig = src;
            int bang = orig.indexOf("!/");
            if (bang > 0) orig = orig.substring(0, bang);  /* 去掉缩略/水印参数，取原图 */
            if (key > best) {
                best = key;
                bestYm = String.format(Locale.US, "%d-%02d", y, mo);
                bestUrl = orig;
            }
        }
        return bestUrl == null ? null : new String[]{bestYm, bestUrl};
    }

    private String httpGetText(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
                    + "Chrome/120 Mobile Safari/537.36");
            c.setRequestProperty("Referer", "https://mzh.moegirl.org.cn/");
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private boolean httpDownload(String url, File dst) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(40000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
                    + "Chrome/120 Mobile Safari/537.36");
            c.setRequestProperty("Referer", "https://mzh.moegirl.org.cn/");
            int code = c.getResponseCode();
            if (code != 200) return false;
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 64L * 1024 * 1024) break;      /* 保险：超过 64MB 认为不是图 */
            }
            out.close();
            in.close();
            return total > 20 * 1024;                      /* 太小的多半是错误页 */
        } catch (Throwable e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 显示本地那张课表图：整屏、宽度铺满、可双指放大 */
    private void showScheduleImage() {
        File f = keihyoFile();
        if (!f.exists()) {
            toast("还没下到课表图");
            return;
        }
        if (guideOverlay == null) buildGuideOverlay();
        if (guideOverlay == null) return;
        guideIsSchedule = true;
        if (guideRefreshTv != null) guideRefreshTv.setVisibility(View.VISIBLE);
        guideCurUrl = "";
        String m = keihyoMonth();
        guideCurTitle = m.isEmpty() ? "最新课表" : m;   /* 看图页标题只要年月，不带「自动更新」 */
        guideTitleTv.setTextSize(13);
        guideTitleTv.setText(guideCurTitle);
        refreshKeihyoRow();
        guideOverlay.setVisibility(View.VISIBLE);
        if (navBarView != null) navBarView.setVisibility(View.GONE);
        /* 纯看图：整页只有这一张图，左右贴边、上下自由滑动、可双指放大；底色跟着主题 */
        String dir = f.getParentFile() == null ? VdCore.OUT_DIR : f.getParentFile().getAbsolutePath();
        int viewerBg = Theme.dark ? 0xFF0B0A0B : 0xFFE9E6E7;
        String bgHex = String.format("#%06X", 0xFFFFFF & viewerBg);
        String html = "<html><head><meta name='viewport' content='width=device-width, "
                + "initial-scale=1, maximum-scale=6, user-scalable=yes'>"
                + "<style>html,body{margin:0;padding:0;background:" + bgHex + ";overflow-x:hidden}"
                + "img{display:block;width:100%;height:auto}"
                + ".tip{color:" + (Theme.dark ? "#A2969B" : "#8A8386")
                + ";font:14px/1.6 sans-serif;padding:24px 16px}</style></head>"
                + "<body><img src='keihyo.jpg' onerror=\"this.style.display='none';"
                + "document.getElementById('t').style.display='block';\">"
                + "<div id='t' class='tip' style='display:none'>课表图没读出来，点右上「刷新」重新下载</div>"
                + "</body></html>";
        if (guideMoreTv != null) guideMoreTv.setVisibility(View.GONE);   /* 看图页不需要「⋯」 */
        if (guideRefreshTv != null) guideRefreshTv.setVisibility(View.VISIBLE);   /* 课表要能重新抓 */
        try { guideWeb.clearHistory(); } catch (Throwable ignored) {}   /* 看图页没有上一页可退 */
        guideForceDark(WebSettings.FORCE_DARK_OFF);   /* 看图页绝不让算法改色，图片保持原色 */
        try {
            guideWeb.getSettings().setAllowFileAccess(true);
            guideWeb.setBackgroundColor(viewerBg);
        } catch (Throwable ignored) {}
        guideWeb.loadDataWithBaseURL("file://" + dir + "/", html, "text/html", "UTF-8", null);
    }

    /* ======================= 刀帐一览：自有页面（全部读安装包内置资源，不联网） ======================= */

    private boolean guideIsSword = false;
    private boolean guideIsDrop = false;   /* 掉率统计：同样是纯内置页 */
    private TextView guideRefreshTv = null;   /* 只在网页/课表页显示，刀帐一览不需要刷新 */
    private volatile boolean swordBusy = false;
    /** 每项：{番号, 名称, 刀种, 缩略图地址, 八项数值(用|分隔)} */
    private final java.util.List<String[]> swordEntries = new java.util.ArrayList<>();
    private static final String SW_KINDS = "短刀,胁差,打刀,太刀,大太刀,枪,薙刀,剑";

    private File swordDir() { return new File(VdCore.OUT_DIR, "swordbook"); }
    /* 名单和卡图都只在安装包里，输出目录下不再有 swordbook/，这里只留删除旧目录用的路径 */

    /** App 里所有的图（内置卡图、缓存图、截图、地图预设）都不该出现在相册 */
    private void hideImagesFromGallery() {
        File root = new File(VdCore.OUT_DIR);
        try { if (!root.exists()) root.mkdirs(); } catch (Throwable ignored) {}
        File nmRoot = new File(root, ".nomedia");
        boolean fresh = !nmRoot.exists();
        /* 每次启动都确认这个标记还在（以前「清除缓存」会把它当散文件删掉，删了图就被相册收走） */
        if (fresh) { try { new java.io.FileOutputStream(nmRoot).close(); } catch (Throwable ignored) {} }
        if (!fresh) return;         /* 标记补过一次就不再重扫，平时不打扰扫描器 */
        try {
            java.util.List<String> paths = new java.util.ArrayList<>();
            collectImages(root, paths, 0);
            if (paths.isEmpty()) return;
            /* 已隐藏的文件重新扫描会被移出媒体库，相册里就不再显示 */
            android.media.MediaScannerConnection.scanFile(getApplicationContext(),
                    paths.toArray(new String[0]), null, null);
        } catch (Throwable ignored) {}
    }

    private void collectImages(File dir, java.util.List<String> out, int depth) {
        if (dir == null || depth > 3 || out.size() >= 800) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { collectImages(f, out, depth + 1); continue; }
            String n = f.getName().toLowerCase(Locale.US);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))
                out.add(f.getAbsolutePath());
        }
    }

    /**
     * 把媒体库里属于本 App 缓存目录的图片记录清掉：旧版本写进去的那几张（课表、截图）已经进了相册，
     * 光靠 .nomedia 只挡新增、清不掉老记录，所以这里用 shell 直接删一次库里的行。只删本 App 目录下的。
     */
    private static boolean galleryPurged = false;

    private void purgeGalleryRecords() {
        try {
            if (galleryPurged || core == null) return;
            galleryPurged = true;
            String d = VdCore.OUT_DIR;
            /* 每次启动都清一遍：.nomedia 只挡新增，已经被媒体库收进去的老记录得这么删 */
            core.sh("content delete --uri content://media/external/images/media "
                    + "--where \"_data LIKE '" + d + "/%'\"");
        } catch (Throwable ignored) {}
    }

    /** 打开刀帐一览（自有页面，不用网页外壳） */
    private void openSwordList() {
        if (guideOverlay == null) buildGuideOverlay();
        if (guideOverlay == null) { toast("资料页没建起来"); return; }
        guideIsSword = true;
        guideIsDrop = false;
        guideIsSchedule = false;
        guideCurUrl = "";
        guideCurTitle = "刀帐一览（更新日期：" + swordUpdatedDate() + "）";
        if (guideTitleTv != null) {
            guideTitleTv.setText(guideCurTitle);
            guideTitleTv.setTextSize(12);   /* 带日期后缩一号，避免截断 */
        }
        if (guideMoreTv != null) guideMoreTv.setVisibility(View.GONE);
        if (guideRefreshTv != null) guideRefreshTv.setVisibility(View.GONE);   /* 刀帐全内置，不需要刷新 */
        guideOverlay.setVisibility(View.VISIBLE);
        if (navBarView != null) navBarView.setVisibility(View.GONE);
        guideForceDark(WebSettings.FORCE_DARK_OFF);     /* 自己的页面不吃网页夜间化 */
        swordEntries.clear();
        loadSwordCache();          /* 名单只读安装包，装新版天然生效 */
        showSwordHtml();
        hideImagesFromGallery();
        purgeCachedSwordImgs();
    }

    private void showSwordHtml() {
        if (guideWeb == null) return;
        String html = swordHtml();
        try {
            guideWeb.getSettings().setAllowFileAccess(true);
            guideWeb.setBackgroundColor(C_BG);
        } catch (Throwable ignored) {}
        try { guideWeb.clearHistory(); } catch (Throwable ignored) {}
        guideWeb.loadDataWithBaseURL(SW_BASE, html, "text/html", "UTF-8", null);
    }

    /** 卡图走这个虚拟地址，由 WebViewClient 拦下来直接从安装包读，不落缓存目录 */
    private static final String SW_BASE = "https://swordbook.local/";
    private java.util.Set<String> swordAssetNames = null;

    private boolean swordAssetHas(String fname) {
        java.util.Set<String> s = swordAssetNames;
        if (s == null) {
            s = new java.util.HashSet<>();
            try {
                String[] a = getAssets().list("swordbook/img");
                if (a != null) for (String n : a) s.add(n);
            } catch (Throwable ignored) {}
            swordAssetNames = s;
        }
        return s.contains(fname);
    }

    private String hex(int c) { return String.format("#%06X", 0xFFFFFF & c); }

    private String swordHtml() {
        StringBuilder cs = new StringBuilder();
        for (String[] e : swordEntries) {
            boolean kiwa = e.length > 5 && "1".equals(e[5]);
            String noTxt = swordNoText(e[0]);
            String fname = imgFileName(e);
            String imgName = "img/" + fname;
            boolean has = swordAssetHas(fname);
            cs.append("<div class='cd' data-no='").append(noTxt)
              .append("' data-nm='").append(esc(e[1]).toLowerCase())
              .append("' data-k='").append(esc(e[2]))
              .append("' data-kw='").append(kiwa ? "1" : "0").append("'>");
            cs.append("<div class='no'>").append(swordNoKanji(e[0])).append("</div>");
            cs.append("<div class='pic");
            if (!has) cs.append(" miss");
            cs.append("'>");
            if (has) {
                cs.append("<img src='").append(imgName).append("' onload='ok(this)' onerror='bad(this)'>");
            }
            // 卡面右下角的粉色“極”字角标已按用户要求移除；极化只靠上方筛选标签区分
            cs.append("</div>");
            cs.append("<div class='nm'>").append(esc(e[1])).append("</div></div>");
        }

        StringBuilder chips = new StringBuilder();
        chips.append("<div class='ch on' data-k=''>全部</div>");
        for (String k : SW_KINDS.split(",")) {
            boolean any = false;
            for (String[] e : swordEntries) if (k.equals(e[2])) { any = true; break; }
            if (any) chips.append("<div class='ch' data-k='").append(k).append("'>").append(k).append("</div>");
        }

        String bg = hex(C_BG), cardC = hex(C_CARD), soft = hex(Theme.soft), soft2 = hex(Theme.soft2),
                line = hex(Theme.line), title = hex(Theme.title), text = hex(Theme.text),
                sub = hex(Theme.sub), prim = hex(Theme.primary), onp = hex(Theme.onPrimary);

        return "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1'>"
            + "<style>"
            + "*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent}"
            + "body{background:" + bg + ";font-family:sans-serif;padding:0 0 20px}"
            + ".hd{padding:12px 12px 0}"
            + "#q{width:100%;height:44px;border:0;border-radius:22px;background:" + soft
            + ";color:" + text + ";font-size:13px;padding:0 16px;outline:none}"
            + "#q::placeholder{color:" + sub + "}"
            + ".chs{display:flex;flex-wrap:wrap;gap:7px;margin-top:11px}"
            + ".ch{height:26px;line-height:26px;padding:0 10px;border-radius:13px;background:" + soft
            + ";color:" + sub + ";font-size:12px}"
            + ".ch.on{background:" + prim + ";color:" + onp + "}"
            + ".chs2{margin-top:7px}"
            + ".g{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:6px;padding:0 12px;margin-top:13px}"
            + ".cd{min-width:0}"
            + ".no{color:" + sub + ";font-size:7.5px;letter-spacing:-.2px;line-height:11px;text-align:center;"
            + "margin-bottom:3px;height:11px;white-space:nowrap;overflow:visible}"
            + ".pic{position:relative;width:100%;padding-top:142.6%;border-radius:9px;overflow:hidden;background:" + soft2
            + ";border:1px solid " + line + "}"
            + ".pic img{position:absolute;left:0;top:0;width:100%;height:100%;object-fit:cover;display:block}"
            + ".pic.miss{background:repeating-linear-gradient(45deg," + soft + " 0 6px," + soft2 + " 6px 12px);border-style:dashed}"
            + ".pic.miss:after{content:'未收录';position:absolute;left:0;right:0;top:50%;margin-top:-7px;"
            + "text-align:center;color:" + sub + ";font-size:10px}"
            + ".kw{position:absolute;right:3px;bottom:3px;background:" + prim + ";color:" + onp
            + ";font-size:8px;line-height:13px;height:13px;padding:0 4px;border-radius:7px;font-weight:normal;opacity:.95}"
            + ".nm{color:" + title + ";font-size:9.5px;line-height:13px;text-align:center;margin-top:5px;height:26px;"
            + "white-space:normal;word-break:break-all;overflow:visible}"
            + ".cd.off{display:none}"
            + ".tip{color:" + sub + ";font-size:12px;padding:26px 14px;text-align:center}"
            + "</style></head><body>"
            + "<div class='hd'>"
            + "<input id='q' placeholder='搜索刀名或番号' autocomplete='off'>"
            + "<div class='chs' id='chs'>" + chips + "</div>"
            + "<div class='chs chs2' id='chs2'>"
            + "<div class='ch on' data-w=''>全部</div>"
            + "<div class='ch' data-w='0'>初始</div>"
            + "<div class='ch' data-w='1'>极化</div>"
            + "</div></div>"
            + "<div class='g' id='g'>" + cs + "</div>"
            + (swordEntries.isEmpty() ? "<div class='tip'>刀帐名单为空</div>" : "")
            + "<script>"
            + "function ok(i){i.parentNode.classList.remove('miss');}"
            + "function bad(i){var p=i.parentNode;i.style.display='none';p.classList.add('miss');}"
            + "var K='',W='';"
            + "function f(){var q=document.getElementById('q').value.trim().toLowerCase();"
            + "var qd=q.replace(/[#＃第]/g,'');var qn=/^[0-9]+$/.test(qd)?String(parseInt(qd,10)):'';"
            + "var a=document.querySelectorAll('.cd');for(var k=0;k<a.length;k++){var c=a[k];"
            + "var n=c.getAttribute('data-nm'),no=c.getAttribute('data-no'),kd=c.getAttribute('data-k'),kw=c.getAttribute('data-kw');"
            + "var hit=(q===''||n.indexOf(q)>=0||(qn?String(parseInt(no,10)||0)===qn:no.indexOf(q)>=0))&&(K===''||kd===K)&&(W===''||kw===W);"
            + "c.classList.toggle('off',!hit);}}"
            + "document.getElementById('q').oninput=f;"
            + "var chs=document.querySelectorAll('#chs .ch');"
            + "for(var k=0;k<chs.length;k++){(function(el){el.onclick=function(){"
            + "for(var j=0;j<chs.length;j++)chs[j].classList.remove('on');el.classList.add('on');K=el.getAttribute('data-k');f();};})(chs[k]);}"
            + "var sgs=document.querySelectorAll('#chs2 .ch');"
            + "for(var k=0;k<sgs.length;k++){(function(el){el.onclick=function(){"
            + "for(var j=0;j<sgs.length;j++)sgs[j].classList.remove('on');el.classList.add('on');W=el.getAttribute('data-w');f();};})(sgs[k]);}"
            + "</script></body></html>";
    }


    /* ======================= 掉率统计：自有页面（数据随安装包下发，不联网） ======================= */

    /** 掉率库的更新日期：读内置 drop/updated.txt；文件缺失时退回安装时间，保证标题不空 */
    private String dropUpdatedDate() {
        String d = "";
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("drop/updated.txt"), "UTF-8"));
            String line = r.readLine();
            r.close();
            if (line != null) d = line.trim();
        } catch (Throwable ignored) {}
        if (d.length() >= 8) return d;
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date(pi.lastUpdateTime));
        } catch (Throwable t) {
            return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date());
        }
    }

    private static String assetText(android.content.res.AssetManager am, String name) {
        java.io.InputStream in = null;
        try {
            in = am.open(name);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 打开掉率统计（和刀帐一览同一套外壳：标题带更新日期、纯内置、不联网） */
    private void openDropStats() {
        if (guideOverlay == null) buildGuideOverlay();
        if (guideOverlay == null) { toast("资料页没建起来"); return; }
        guideIsSword = false;
        guideIsDrop = true;
        guideIsSchedule = false;
        guideCurUrl = "";
        guideCurTitle = "掉率统计（更新日期：" + dropUpdatedDate() + "）";
        if (guideTitleTv != null) {
            guideTitleTv.setText(guideCurTitle);
            guideTitleTv.setTextSize(12);   /* 带日期后缩一号，跟刀帐一览一致 */
        }
        if (guideMoreTv != null) guideMoreTv.setVisibility(View.GONE);
        if (guideRefreshTv != null) guideRefreshTv.setVisibility(View.GONE);   /* 纯内置，没有可刷的东西 */
        guideOverlay.setVisibility(View.VISIBLE);
        if (navBarView != null) navBarView.setVisibility(View.GONE);
        guideForceDark(WebSettings.FORCE_DARK_OFF);   /* 自己的页面自带配色，不让网页夜间化改色 */
        showDropHtml();
    }

    /** 把内置库塞进页面模板后交给 WebView：颜色全部取自当前主题色板 */
    private void showDropHtml() {
        if (guideWeb == null) return;
        String tpl = assetText(getAssets(), "drop/page.html");
        String json = assetText(getAssets(), "drop/stats.json");
        if (tpl == null || json == null) {
            guideWeb.loadDataWithBaseURL(null, "<html><body style='background:#161314;color:#A2969B;"
                    + "font:14px/1.7 sans-serif;padding:28px'>掉率数据没打进安装包</body></html>",
                    "text/html", "UTF-8", null);
            return;
        }
        String html = tpl
                .replace("__BG__", hex(C_BG))
                .replace("__SOFT__", hex(Theme.soft))
                .replace("__CARD__", hex(C_CARD))
                .replace("__LINE__", hex(Theme.line))
                .replace("__TITLE__", hex(Theme.title))
                .replace("__TEXT__", hex(Theme.text))
                .replace("__SUB__", hex(Theme.sub))
                .replace("__PRIM__", hex(Theme.primary))
                .replace("__ONP__", hex(Theme.onPrimary))
                .replace("__PRI__", hex(Theme.primaryD))
                .replace("__WARN__", hex(Theme.warn))
                .replace("__DATA__", json);
        try {
            guideWeb.getSettings().setAllowFileAccess(true);
            guideWeb.setBackgroundColor(C_BG);
        } catch (Throwable ignored) {}
        try { guideWeb.clearHistory(); } catch (Throwable ignored) {}
        guideWeb.loadDataWithBaseURL("https://dropstats.local/", html, "text/html", "UTF-8", null);
    }

    private String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("'", "&#39;").replace("\"", "&quot;");
    }

    /* ---------------- 名单：只读安装包 ---------------- */

    /** 名单全在安装包里：每次直接读 assets/swordbook/list.txt，不落盘、不读本地副本 */
    private void loadSwordCache() {
        swordEntries.clear();
        readAssetList();
    }

    /** 静默比对：打开刀帐页时先问服务器「有没有变」，没变就什么都不做 */
    /** 名单内容签名：番号+名称+数值，任何一项变了都算变 */
    /** 带 If-None-Match / If-Modified-Since 的抓取：304 返回 null，200 顺手把校验标记写回 et */
    /** 极刀图补全：拿到极卡就回写名单并刷新页面 */
    /** 极刀图：只收萌百单振页里的「极 图鉴 / 极 刀帐」卡，没有就留空 */
    private static int swordNoVal(String raw) {
        try { return Integer.parseInt(raw); } catch (Throwable t) { return 9999; }
    }

    private static String swordNoText(String raw) {
        return String.format("%03d", swordNoVal(raw) % 10000);
    }

    /** 番号汉字写法，照游戏刀帐卡头「二百六十四番」的格式 */
    /** 刀帐图鉴的更新日期：读内置 swordbook/updated.txt，里面写的是这份图鉴名单最近一次
     *  增/删/改的日期；文件缺失时退回安装时间，保证不会显示空 */
    private String swordUpdatedDate() {
        String d = "";
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("swordbook/updated.txt"), "UTF-8"));
            String line = r.readLine();
            r.close();
            if (line != null) d = line.trim();
        } catch (Throwable ignored) {}
        if (d.length() >= 8) return d;
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date(pi.lastUpdateTime));
        } catch (Throwable t) {
            return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(new java.util.Date());
        }
    }

    private static String swordNoKanji(String raw) {
        return kanjiNum(swordNoVal(raw) % 10000) + "番";
    }

    private static final String[] KANJI_D = {"", "一", "二", "三", "四", "五", "六", "七", "八", "九"};

    private static String kanjiNum(int n) {
        if (n <= 0) return "〇";   /* 刀帳用「〇番」，不是「零番」 */
        if (n > 999) return String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        int h = n / 100, r = n % 100;
        if (h > 0) {
            if (h > 1) sb.append(KANJI_D[h]);
            sb.append("百");
        }
        if (r > 0) {
            if (r < 10) {
                sb.append(KANJI_D[r]);
            } else {
                int t = r / 10;
                if (t > 1) sb.append(KANJI_D[t]);
                sb.append("十");
                if (r % 10 > 0) sb.append(KANJI_D[r % 10]);
            }
        }
        return sb.toString();
    }

    private static String swordKey(String n) {
        return n == null ? "" : n.replace(" ", "").replace("\u00b7", "").replace("・", "").trim();
    }

    /** 边下边找：读到 needle 或到 maxBytes 就停，省流量 */
    /** 数值表：番号 + 刀剑名 + 八项初始值（生存/打击/统率/机动/冲力/必杀/侦查/隐蔽） */
    /** 刀种页：按 8 个刀种小节取名字 → 刀种 */
    /** 刀帐页的图墙：title + img src，取第一张当缩略图 */
    /** 刀种兜底：刀种页把新刀归错（比如火车切被列进「剑」）时，去它自己页面读「种类」 */
    /** 极化总表：带日期那一行里的链接就是已实装极化的刀 */
    /** 数值表里没给极行的刀，按极化总表补一条极条目（数值留空） */
    /** 缩略图下载：只要不是错误页就行，体积阈值放宽到 4KB */
    /* ---------------- 卡图：全部来自内置 assets，不联网 ---------------- */

    /** 卡图文件名：默认按游戏内刀帳番号三位补零命名「264.jpg」；
     *  重号或特殊条目用 list 第 4 栏 @key 指定 */
    private static String imgFileName(String[] e) {
        String k = e.length > 3 ? e[3] : "";
        if (k != null && k.startsWith("@")) return k.substring(1) + ".jpg";
        int n = swordNoVal(e[0]);
        String base = n >= 9999 ? "x" + Integer.toHexString(swordKey(e[1]).hashCode())
                                 : String.format("%03d", n);
        return base + ".jpg";
    }

    private void readAssetList() {
        try {
            java.io.InputStream in = getAssets().open("swordbook/list.txt");
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 5) continue;
                swordEntries.add(new String[]{p[0], p[1], p[2], p[3], p[4],
                        p.length > 5 ? p[5] : "0", p.length > 6 ? p[6] : ""});
            }
            r.close();
            java.util.Collections.sort(swordEntries, (a, b) -> swordNoVal(a[0]) - swordNoVal(b[0]));
            VdService.logS("刀帐：内置名单已载入 " + swordEntries.size() + " 条");
        } catch (Throwable t) {
            VdService.logS("刀帐：内置名单读失败 " + t);
        }
    }

    /** 刀帐名单和卡图全在安装包里：旧版本留在 AutoTR/swordbook/ 的名单副本和图片整目录删掉，之后不再创建 */
    private void purgeCachedSwordImgs() {
        new Thread(() -> {
            File d = swordDir();
            if (!d.exists()) return;
            int n = 0;
            long bytes = 0;
            try {
                java.io.File[] fs = d.listFiles();
                if (fs != null) for (File f : fs) { bytes += sizeOf(f); n += countOf(f); }
                deleteTree(d);
            } catch (Throwable ignored) {}
            if (n > 0) VdService.logS("刀帐：删掉旧版本留下的缓存副本 " + n + " 个文件，"
                    + (bytes / 1024) + " KB");
        }).start();
    }

    private static long sizeOf(File f) {
        if (f == null) return 0;
        if (f.isFile()) return f.length();
        File[] fs = f.listFiles();
        long s = 0;
        if (fs != null) for (File c : fs) s += sizeOf(c);
        return s;
    }

    private static int countOf(File f) {
        if (f == null) return 0;
        if (f.isFile()) return 1;
        File[] fs = f.listFiles();
        int n = 0;
        if (fs != null) for (File c : fs) n += countOf(c);
        return n;
    }

    /**
     * 资料页入口，放在任务页「资料查询」这一屏。
     * 只放一个搜索框、四个分类入口、几条常用直达和「最近打开」；点任何一项都在 App 内部的网页容器里
     * 打开，不跳系统浏览器。内容实时从萌娘百科取，安装包里不带任何资料数据。
     */
    private View pageGuide() {
        ScrollView sv = new ScrollView(this);
        guideScrollHost = sv;
        sv.setBackgroundColor(C_BG);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(16));
        sv.addView(c);

        /* 分类 */
        LinearLayout c2 = card();
        c2.addView(subTitle("资料分类"));
        String[][] q = {
                {"刀帐一览", "番号 · 分类", "刀剑乱舞:刀帐"},
                {"掉率统计", "合战场数据", ""}
        };
        int qn = q.length;
        for (int r = 0; r < (qn + 1) / 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rl2 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rl2.setMargins(0, dp(8), 0, 0);
            row.setLayoutParams(rl2);
            for (int k = 0; k < 2; k++) {
                int idx = r * 2 + k;
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                blp.setMargins(k == 0 ? 0 : dp(8), 0, k == 0 ? dp(8) : 0, 0);
                if (idx >= qn) {   /* 条目为奇数时留半宽空位，卡片尺寸保持一致 */
                    View blank = new View(this);
                    blank.setLayoutParams(blp);
                    row.addView(blank);
                    continue;
                }
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(12), dp(11), dp(12), dp(11));
                GradientDrawable gb = new GradientDrawable();
                gb.setColor(Theme.soft);
                gb.setCornerRadius(dp(12));
                box.setBackground(gb);
                box.setLayoutParams(blp);

                LinearLayout head = new LinearLayout(this);
                head.setOrientation(LinearLayout.HORIZONTAL);
                TextView h1 = new TextView(this);
                h1.setText(q[idx][0]);
                h1.setTextSize(13);
                h1.setTypeface(null, Typeface.BOLD);
                h1.setTextColor(C_TEXT);
                head.addView(h1, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView arrow = new TextView(this);
                arrow.setText("›");
                arrow.setTextSize(15);
                arrow.setTextColor(C_MAIN);
                head.addView(arrow);
                box.addView(head);

                TextView h2 = new TextView(this);
                h2.setText(q[idx][1]);
                h2.setTextSize(11);
                h2.setTextColor(C_SUB);
                h2.setPadding(0, dp(5), 0, 0);
                box.addView(h2);

                final String page = q[idx][2];
                if (idx == 0) {
                    box.setOnClickListener(v -> openSwordList());   /* 刀帐一览走自有页面 */
                } else if (idx == 1) {
                    box.setOnClickListener(v -> openDropStats());   /* 掉率统计也走自有页面 */
                } else {
                    box.setOnClickListener(v -> openGuide(GUIDE_VIEW + Uri.encode(page), q[idx][0]));
                }
                row.addView(box);
            }
            c2.addView(row);
        }

        /* 常用直达 */
        LinearLayout c3 = card();
        c3.addView(subTitle("常用直达"));
        String[][] hot = {
                {"最新课表", "", ""}
        };
        for (int i = 0; i < hot.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            TextView a = new TextView(this);
            a.setText(i == 0 ? keihyoTitle() : hot[i][0]);
            if (i == 0) guideHotTitleTv = a;
            a.setTextSize(13);
            a.setTextColor(C_TEXT);
            row.addView(a, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            /* 中间留弹簧，把右侧的东西顶到最右边 */
            View sp = new View(this);
            row.addView(sp, new LinearLayout.LayoutParams(0, dp(1), 1f));

            TextView b = new TextView(this);
            b.setText(i == 0 ? keihyoLabel() : hot[i][1]);
            b.setTextSize(11);
            b.setTextColor(C_SUB);
            b.setGravity(Gravity.CENTER);
            if (i == 0) {
                /* 「最新课表」右侧做成胶囊按钮，一眼看出能点 */
                guideHotNoteTv = b;
                b.setTextColor(C_MAIN_D);
                b.setTypeface(null, Typeface.BOLD);
                GradientDrawable chip = new GradientDrawable();
                chip.setColor(Theme.soft);
                chip.setStroke(dp(1), C_LINE);
                chip.setCornerRadius(dp(14));
                b.setBackground(chip);
                b.setPadding(dp(10), dp(5), dp(10), dp(5));
            }
            row.addView(b, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView ar = new TextView(this);
            ar.setText("›");
            ar.setTextSize(15);
            ar.setTextColor(C_SUB);
            ar.setPadding(dp(8), 0, 0, 0);
            row.addView(ar);
            final int idx = i;
            row.setOnClickListener(v -> {
                if (hot[idx][2].isEmpty()) openSchedule();
                else openGuide(GUIDE_VIEW + Uri.encode(hot[idx][2]), hot[idx][0]);
            });
            c3.addView(row);
            if (i < hot.length - 1) {
                View dv = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
                dv.setLayoutParams(dlp);
                dv.setBackgroundColor(C_LINE);
                c3.addView(dv);
            }
        }
        c.addView(c3);
        c.addView(c2);          /* 常用直达排在「搜索资料」下面，资料分类往后放 */


        return sv;
    }

    /**
     * 站内搜索，范围锁死在刀剑乱舞系列里。
     * 萌百的搜索支持 intitle: 关键字，这里固定拼成「intitle:刀剑乱舞 关键词」，
     * 只会命中标题带「刀剑乱舞」的页面（刀帐词条、合战场、活动、回想等），不会搜出全站别的东西。
     */
    private void searchGuide(String kw) {
        String k = kw == null ? "" : kw.trim();
        if (k.isEmpty()) {
            toast("先输入刀名或活动名");
            return;
        }
        String q = k.contains("刀剑乱舞") ? k : "intitle:刀剑乱舞 " + k;
        openGuide(GUIDE_SEARCH + Uri.encode(q), "搜索：" + k);
    }

    /** 建出覆盖整屏的资料页容器（懒创建，第一次点入口时才建，平时不占内存） */
    private void buildGuideOverlay() {
        FrameLayout ov = new FrameLayout(this);
        ov.setBackgroundColor(C_BG);
        ov.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), 0, dp(6), 0);
        bar.setBackgroundColor(C_BG);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50)));

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTypeface(null, Typeface.BOLD);
        back.setTextColor(C_MAIN_D);
        back.setPadding(dp(8), dp(10), dp(8), dp(10));
        back.setOnClickListener(v -> closeGuide());
        bar.addView(back);

        guideTitleTv = new TextView(this);
        guideTitleTv.setTextSize(13);
        guideTitleTv.setTypeface(null, Typeface.BOLD);
        guideTitleTv.setTextColor(C_TITLE);
        guideTitleTv.setGravity(Gravity.CENTER);
        guideTitleTv.setSingleLine(true);
        guideTitleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(guideTitleTv, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = new TextView(this);
        refresh.setText("刷新");
        refresh.setTextSize(13);
        refresh.setTextColor(C_SUB);
        refresh.setPadding(dp(8), dp(10), dp(8), dp(10));
        refresh.setOnClickListener(v -> {
            if (guideIsSchedule) {
                fetchKeihyo(true);          /* 课表页的刷新 = 重新抓一次官方月表 */
                return;
            }
            if (guideIsDrop) {
                /* 掉率数据随安装包下发，App 不联网抓：这里只重画一次页面 */
                showDropHtml();
                toast("掉率数据随版本下发，装新版才会更新");
                return;
            }
            if (guideIsSword) {
                /* 刀帐全内置：刷新 = 重读内置名单、重绘页面、清掉缓存副本，不联网 */
                swordEntries.clear();
                loadSwordCache();
                showSwordHtml();
                purgeCachedSwordImgs();
                toast("刀帐已按安装包重载");
                return;
            }
            if (guideWeb != null) guideWeb.reload();
        });
        bar.addView(refresh);

        TextView more = new TextView(this);
        more.setText("⋯");
        more.setTextSize(16);
        more.setTextColor(C_SUB);
        more.setPadding(dp(10), dp(6), dp(10), dp(6));
        more.setOnClickListener(this::guideMenu);
        guideMoreTv = more;
        guideRefreshTv = refresh;
        bar.addView(more);

        col.addView(bar);
        View line = new View(this);
        line.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        line.setBackgroundColor(C_LINE);
        col.addView(line);

        guideWeb = new WebView(this);
        guideWeb.setBackgroundColor(C_BG);
        guideWeb.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setupGuideWeb();
        col.addView(guideWeb);

        ov.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        guideOverlay = ov;
        if (bodyHost != null) {
            bodyHost.addView(ov, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
    }

    private void setupGuideWeb() {
        WebSettings ws = guideWeb.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        /* 不做整页缩放：让移动版网页自己排版，图片永远按网页给的尺寸等比显示，不会被拉变形 */
        ws.setLoadWithOverviewMode(false);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(100);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        try {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        } catch (Throwable ignored) {}
        if (Theme.dark) guideForceDark(WebSettings.FORCE_DARK_ON);
        guideWeb.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view,
                                                                           android.webkit.WebResourceRequest req) {
                /* 刀帐卡图：直接读安装包里的 assets，不落缓存目录、不联网 */
                try {
                    android.net.Uri u = req == null ? null : req.getUrl();
                    if (u == null || !"swordbook.local".equals(u.getHost())) return null;
                    String p = u.getPath();
                    if (p == null || !p.startsWith("/img/")) return null;
                    String fname = p.substring(5);
                    if (fname.indexOf('/') >= 0 || fname.contains("..") || fname.isEmpty()) return null;
                    java.io.InputStream in = null;
                    try { in = getAssets().open("swordbook/img/" + fname); } catch (Throwable ignored) {}
                    if (in == null) return new android.webkit.WebResourceResponse(
                            "image/jpeg", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
                    return new android.webkit.WebResourceResponse("image/jpeg", "UTF-8", in);
                } catch (Throwable ignored) {
                    return null;
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url != null && url.startsWith("tr://tip/")) {
                    toast("详情页还没做，这一版先看列表");
                    return true;
                }
                if (url != null && url.startsWith("tr://sword/")) return true;   /* 旧写法兜底，不跳网页 */
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (Theme.dark && !guideIsSchedule) {
                    /* 先让站点自己的深色皮肤生效；生效了就把 WebView 的算法夜间化关掉，
                       只让网站自己压背景和文字，图片保持原色，不被算法改色 */
                    view.evaluateJavascript(
                            "(function(){var e=document.documentElement,"
                            + "c='skin-theme-clientpref-night';"
                            + "if(!e.classList.contains(c)){e.classList.add(c);}"
                            + "return e.classList.contains(c)?'1':'0';})()",
                            has -> {
                                if ("\"1\"".equals(has)) guideForceDark(WebSettings.FORCE_DARK_OFF);
                            });
                }
            }

            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest req,
                                        android.webkit.WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    toast("页面没加载出来，点右上「刷新」重试");
                }
            }
        });
    }

    /** 网页夜间化开关（只影响网页渲染，不碰任何跑图参数） */
    private void guideForceDark(int mode) {
        if (guideWeb == null) return;
        try {
            guideWeb.getSettings().setForceDark(mode);
        } catch (Throwable ignored) {}
    }

    /** 在 App 内部打开一页资料：不跳浏览器，标题栏换成自己的 */
    private void openGuide(String url, String title) {
        if (url == null || url.isEmpty()) return;
        if (guideOverlay == null) buildGuideOverlay();
        if (guideOverlay == null) {
            toast("资料页没建起来");
            return;
        }
        guideIsSchedule = false;
        guideIsSword = false;
        guideIsDrop = false;
        if (guideMoreTv != null) guideMoreTv.setVisibility(View.VISIBLE);
        if (guideRefreshTv != null) guideRefreshTv.setVisibility(View.VISIBLE);
        guideCurUrl = url;
        guideCurTitle = title == null ? "" : title;
        if (guideTitleTv != null) {
            guideTitleTv.setText(guideCurTitle);
            guideTitleTv.setTextSize(13);
        }
        guideOverlay.setVisibility(View.VISIBLE);
        if (navBarView != null) navBarView.setVisibility(View.GONE);
        try { guideWeb.setBackgroundColor(C_BG); } catch (Throwable ignored) {}
        if (Theme.dark) guideForceDark(WebSettings.FORCE_DARK_ON);
        try { guideWeb.clearHistory(); } catch (Throwable ignored) {}   /* 新入口不带旧历史 */
        guideWeb.loadUrl(url);
        try {
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putString("last_guide_title", guideCurTitle)
                    .putString("last_guide_url", url).apply();
            refreshLastGuideRow();
        } catch (Throwable ignored) {}
    }

    private void closeGuide() {
        if (guideOverlay == null) return;
        guideOverlay.setVisibility(View.GONE);
        if (navBarView != null) navBarView.setVisibility(View.VISIBLE);
        if (guideWeb != null) {
            guideWeb.loadUrl("about:blank");
            guideWeb.clearHistory();
        }
    }

    private void guideMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add("在浏览器打开");
        pm.getMenu().add("复制链接");
        pm.getMenu().add("清除网页缓存");
        pm.setOnMenuItemClickListener(item -> {
            String t = String.valueOf(item.getTitle());
            if (t.startsWith("在浏览器")) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(guideCurUrl)));
                } catch (Throwable e) {
                    toast("没有可用的浏览器");
                }
            } else if (t.startsWith("复制链接")) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("url", guideCurUrl));
                    toast("链接已复制");
                } catch (Throwable ignored) {}
            } else {
                if (guideWeb != null) guideWeb.clearCache(true);
                toast("网页缓存已清除");
            }
            return true;
        });
        pm.show();
    }

    /** 「最近打开」那一行跟着更新（打开新页之后立刻反映） */
    private void refreshLastGuideRow() {
        if (lastGuideTv == null) return;
        SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
        String t = sp.getString("last_guide_title", "");
        lastGuideTv.setText(t.isEmpty() ? "还没打开过资料，点上面任意一项开始" : t);
        lastGuideTv.setTextColor(t.isEmpty() ? C_SUB : C_TEXT);
    }

    private View pagePlaceholder(String title, String note) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(C_CARD);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        c.addView(subTitle(title));
        c.addView(subNote(note));
        return c;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void runBg(Runnable r) {
        new Thread(() -> {
            try { r.run(); } catch (Throwable t) { VdService.logS("出错：" + t); }
        }, "ui-task").start();
    }

    private void toast(String s) {
        ui.post(() -> android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show());
    }

    /** 预览：高度按画面真实比例算，不出黑边 */
    private void attachPreview() {
        if (core == null || ivPreview == null) return;
        core.setPreviewDiv(3);
        core.setPreview(bmp -> ui.post(() -> {
            if (prevBmp != null && prevBmp != bmp && !prevBmp.isRecycled()) prevBmp.recycle();
            prevBmp = bmp;
            ivPreview.setImageBitmap(bmp);
            int w = ivPreview.getWidth();
            if (w > 0 && bmp.getWidth() > 0) {
                int h = Math.round((float) w * bmp.getHeight() / bmp.getWidth());
                if (previewBox != null) {
                    ViewGroup.LayoutParams blp = previewBox.getLayoutParams();
                    if (blp.height != h) { blp.height = h; previewBox.setLayoutParams(blp); }
                }
            }
        }), this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (remoteOpening) return;   /* 去全屏页不算切后台 */
        VdService.setAppFg(false);   /* 告诉服务：人不在这，别占着真机屏幕 */
        if (getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY_BG_MODE, true)) return;
        if (Pilot.running) {
            Pilot.stop();
            VdService.logS("后台模式关闭：App 切到后台，已停止任务");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        remoteOpening = false;
        VdService.setAppFg(true);
        attachPreview();
        refreshHome();
        refreshSettings();
        try { ensureKeihyoDaily(); } catch (Throwable ignored) {}
    }

    /* ---------- 到点提醒：前台横幅 / 通知权限 / 页面刷新 ---------- */

    private View bannerView;

    /** 界面在前台、还握着焦点 → 提醒走页面顶部横幅；否则走系统通知栏 */
    boolean isBannerable() {
        try {
            return !isFinishing() && hasWindowFocus();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 顶部横幅：只在界面上叠一层，不接点击（点下去穿透给下面的界面），5 秒自己消失 */
    void showBanner(final String text) {
        runOnUiThread(() -> {
            try {
                final FrameLayout root = findViewById(android.R.id.content);
                if (root == null) return;
                if (bannerView != null) {
                    root.removeView(bannerView);
                    bannerView = null;
                }
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.HORIZONTAL);
                box.setGravity(Gravity.CENTER_VERTICAL);
                box.setPadding(dp(16), dp(13), dp(16), dp(13));
                GradientDrawable g = new GradientDrawable();
                g.setColor(Theme.soft);
                g.setCornerRadius(dp(16));
                box.setBackground(g);
                box.setClickable(false);
                box.setFocusable(false);

                View dot = new View(this);
                GradientDrawable dg = new GradientDrawable();
                dg.setShape(GradientDrawable.OVAL);
                dg.setColor(Theme.ok);
                dot.setBackground(dg);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(9), dp(9));
                dlp.rightMargin = dp(12);
                box.addView(dot, dlp);

                TextView t = new TextView(this);
                t.setText(text);
                t.setTextSize(15);
                t.setTypeface(null, Typeface.BOLD);
                t.setTextColor(Theme.title);
                t.setClickable(false);
                box.addView(t);

                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.TOP;
                lp.setMargins(dp(12), dp(12), dp(12), 0);
                root.addView(box, lp);
                bannerView = box;

                ui.postDelayed(() -> {
                    try {
                        if (bannerView == box) {
                            root.removeView(box);
                            bannerView = null;
                        }
                    } catch (Throwable ignored) {
                    }
                }, 5000);
            } catch (Throwable ignored) {
            }
        });
    }

    /** 实时状态页要拿虚拟屏句柄做手动刷新 */
    VdCore rtCore() {
        return core;
    }

    /** 打开总开关时补一次通知权限；已经给过就直接返回 */
    void askNotifyPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        try {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        } catch (Throwable ignored) {
        }
    }

    /** 实时状态跑完一次，页面上的数跟着换 */
    void refreshRealtimePage() {
        ui.post(() -> {
            try { Realtime.refresh(); } catch (Throwable ignored) {}
        });
    }

    @Override
    protected void onDestroy() {
        if (guideWeb != null) {
            try { guideWeb.destroy(); } catch (Throwable ignored) {}
            guideWeb = null;
        }
        super.onDestroy();
        try { if (screenOffRx != null) unregisterReceiver(screenOffRx); } catch (Throwable ignored) {}
        VdService.SINK = null;
        if (INSTANCE == this) INSTANCE = null;
    }
}