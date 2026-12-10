package vn.smartpay.voice;

import android.content.SharedPreferences;

enum BankSource {
    ZALOPAY("vn.com.vng.zalopay", "ZaloPay"),
    MOMO("com.mservice.momotransfer", "MoMo"),
    TPBANK("com.tpb.mb.gprsandroid", "TPBank"),
    VIETCOMBANK("com.VCB", "Vietcombank"),
    VIETINBANK("com.vietinbank.ipay", "VietinBank");

    final String packageName;
    final String label;

    BankSource(String packageName, String label) {
        this.packageName = packageName;
        this.label = label;
    }

    static BankSource fromPackage(String packageName) {
        for (BankSource source : values()) {
            if (source.packageName.equals(packageName)) {
                return source;
            }
        }
        return null;
    }

    boolean isEnabled(SharedPreferences preferences) {
        return preferences.getBoolean("app:" + packageName, true);
    }

    void setEnabled(SharedPreferences preferences, boolean enabled) {
        preferences.edit().putBoolean("app:" + packageName, enabled).apply();
    }
}
