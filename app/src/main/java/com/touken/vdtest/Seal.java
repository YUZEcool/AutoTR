package com.touken.vdtest;

import android.util.Base64;

import java.nio.charset.StandardCharsets;

/**
 * 文案封存：界面与日志里要显示的品牌串、来源地址，运行时才还原，dex 里不出现明文。
 * 只影响"别人找得到找不到"，不影响任何显示效果与运行速度。
 */
public final class Seal {

    private static final byte[] KEY = {116,114,57,75,120,35,50,113,76,109,90,55,112,86,52,115};

    private static final String[] T = {
            "NQdNJCxx",
            "FVA/EFZQXy8CNxgpA242Fx1WJ1diRwUjOQg=",
            "3OXgxaTIq+TS",
            "ouW919/Ui8yOl9+8nMj60Nbmx4/tpO3f0v/H0cv3nYXC",
            "n6q6l9DBvKrVsI7j",
            "xpzpqvvj0Pne0u/YUvv8WA==",
            "2+zSiPSvlsCNlP3639fUzI75pfDE083K3PPxl7banZuxnvDkmIBQs5rrkuSAreWG1MvcTQ==",
            "l8P9vZPKuYjpkc+qrvGu19/Fhfmyldqxl8z/39PXx4/tpO3f0v/H0cv3laPPn6q6l9DBtYv4sKnWksiprsK31sn2TQ==",
            "o9HT",
            "TZiAULCO45PSuK/ArdTtzIvMh5ffvJzI6A=="
    };

    private Seal() {}

    /** 取第 i 条文案 */
    public static String s(int i) {
        try {
            byte[] b = Base64.decode(T[i], Base64.NO_WRAP);
            for (int k = 0; k < b.length; k++) b[k] = (byte) (b[k] ^ KEY[(k + i) % KEY.length]);
            return new String(b, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    public static String brand() { return s(0); }
    public static String source() { return s(1); }
}
