package com.cyclebell.app.ai;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

/**
 * 接口凭证：每次「生成连接信息」重新生成 16 位随机密钥（X-Api-Key 头或 ?key= 传入）。
 * 密钥存应用私有 SharedPreferences，卸载即清。
 */
public class ApiCredentials {

    private static final String PREFS = "api_creds";
    private static final String K_KEY = "key";
    private static final String K_PORT = "port";

    private final SharedPreferences prefs;

    public ApiCredentials(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 生成新密钥并返回（同时清空旧会话） */
    public String generateKey() {
        String key = newKey();
        prefs.edit().putString(K_KEY, key).apply();
        return key;
    }

    public String currentKey() {
        return prefs.getString(K_KEY, "");
    }

    public boolean hasKey() {
        return !currentKey().isEmpty();
    }

    public void clear() {
        prefs.edit().remove(K_KEY).remove(K_PORT).apply();
    }

    private static String newKey() {
        String chars = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder(16);
        for (int i = 0; i < 16; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
        return sb.toString();
    }
}
