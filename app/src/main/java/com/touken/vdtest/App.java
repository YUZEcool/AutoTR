package com.touken.vdtest;

import android.app.Application;
import android.content.Context;

/**
 * 进程级入口：整个 App 的 Context 都从这里派生，先把字号比例锁死再往下传。
 *
 * 各个 Activity / Service 自己也包了一层 FontFix（防止哪个组件漏掉），
 * 这里是兜底：即便以后新增了页面忘了包，字也不会跟着系统变大变粗。
 */
public class App extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(FontFix.wrap(base));
    }
}
