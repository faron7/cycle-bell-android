package com.cyclebell.app;

import android.content.Context;
import android.content.pm.PackageInfo;

/** 读取本应用 versionName（不用 BuildConfig，两模块各自生成一份会漂移） */
public final class BuildConfigWrapper {

    private BuildConfigWrapper() {}

    public static String versionName(Context c) {
        try {
            PackageInfo pi = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "0.01" : pi.versionName;
        } catch (Exception e) {
            return "0.01";
        }
    }
}
