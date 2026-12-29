package com.luq.phonefilter;

import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.io.InputStream;

/**
 * 通知监听服务：读取通知栏通知 → 本地模型 + 规则判定 →
 * 拦截/折叠：cancelNotification(key) 取消通知并记录；放行：保持原通知。
 */
public class FilterService extends NotificationListenerService {

    public static volatile boolean connected = false;
    /** 引擎初始化失败时的错误信息（App 内展示，便于定位；正常为 null）。 */
    public static volatile String lastError = null;
    private FilterEngine engine;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            FilterEngine.Model model = FilterEngine.loadModel(
                    getAssets().open("model/vocab.txt"),
                    getAssets().open("model/idf.f32"),
                    getAssets().open("model/w.i8"),
                    getAssets().open("model/meta.txt"));
            engine = new FilterEngine(model);
            lastError = null;
        } catch (Throwable e) {
            // 注意：这里必须捕获 Throwable；真机上的正则兼容/初始化错误可能是 Error，不能被 Exception 漏掉
            engine = null;
            lastError = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        connected = false;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (engine == null || sbn == null) return;
        try {
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.equals(getPackageName())) return;
            if ("android".equals(pkg) || "com.android.systemui".equals(pkg)) return;
            Notification n = sbn.getNotification();
            if (n == null) return;
            int flags = n.flags;
            if ((flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
            if ((flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            if ((flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return;

            Bundle ex = n.extras;
            String title = charSeq(ex.get(Notification.EXTRA_TITLE));
            String text = charSeq(ex.get(Notification.EXTRA_TEXT));
            String big = charSeq(ex.get(Notification.EXTRA_BIG_TEXT));
            if (big.length() > text.length()) text = big;
            if (text.trim().isEmpty() && title.trim().isEmpty()) return;

            String appLabel = appLabel(pkg);
            String raw = text.trim().isEmpty() ? title : text;
            // 规则在归一化文本上运行（全角数字/字母→半角等），模型内部同样会做 NFKC；记录里保留原文
            String classify = FilterEngine.normalize(raw);
            FilterEngine.Profile prof = Store.loadProfile(this);
            FilterEngine.Decision d = engine.decide(classify, appLabel, title, prof);
            Store.record(this, appLabel, title, raw, d);

            if (FilterEngine.ACT_BLOCK.equals(d.action) || FilterEngine.ACT_FOLD.equals(d.action)) {
                try {
                    cancelNotification(sbn.getKey());
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
            // 任何异常都不应影响通知系统
        }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) return cs.toString();
        } catch (Exception ignored) {
        }
        return pkg;
    }

    private static String charSeq(Object o) {
        if (o == null) return "";
        if (o instanceof CharSequence) return o.toString();
        return "";
    }
}
