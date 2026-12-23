package com.touken.vdtest;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.security.MessageDigest;

/**
 * 版本来源核对。
 * 只做判定与提示，绝不弹窗、不阻塞、不影响任何功能：
 * 官方包一切照常；被第三方重新打包的包只会在日志和「关于」里多一行说明。
 */
public final class Official {

    /** 期望签名指纹（SHA-256，小写去冒号），分四段放，避免整串出现在 dex 里被一次改干净 */
    private static final String A = "7167ce1960b28f32";
    private static final String B = "752793e3e36feb12";
    private static final String C = "90ea61cf1fc20e19";
    private static final String D = "414c6fee04f7d9e1";

    public static final String SRC = "github.com/YUZEcool/AutoTR";

    private Official() {}

    /** 当前安装包的签名指纹；取不到返回空串 */
    public static String sig(Context c) {
        try {
            PackageInfo pi = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
            if (pi == null || pi.signatures == null || pi.signatures.length == 0) return "";
            byte[] raw = pi.signatures[0].toByteArray();
            byte[] d = MessageDigest.getInstance("SHA-256").digest(raw);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                int v = b & 0xff;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 检查点 1：启动时整串比对 */
    public static boolean atStart(Context c) {
        String h = sig(c);
        return h != null && h.equals(A + B + C + D);
    }

    /** 检查点 2：关于页一行说明（两种结果都正常显示，不打断任何操作） */
    public static String about(Context c) {
        String h = sig(c);
        boolean ok = h != null && h.length() == 64 && h.startsWith(A) && h.endsWith(D);
        return ok ? ("官方版本 · " + SRC) : ("非官方版本（非作者发布）· 官方来源 " + SRC);
    }

    /** 检查点 3：每轮循环轻量判断，只用来在日志里标一行 */
    public static boolean round(Context c) {
        String h = sig(c);
        return h != null && h.indexOf(B) >= 0 && h.indexOf(C) >= 0;
    }
}
