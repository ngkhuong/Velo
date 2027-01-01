package com.velo.browser;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.autofill.AutofillManager;
import android.webkit.WebView;
import android.widget.Toast;

/**
 * Integrates Android's native Autofill framework & Google Password Manager with K34 Browser
 * WebViews (API 26+), while strictly excluding incognito tabs from autofill suggestions/saves.
 */
final class VeloAutofillHelper {

    private static final String TAG = "VeloAutofill";
    static final String GOOGLE_PASSWORDS_URL = "https://passwords.google.com";

    private VeloAutofillHelper() {
    }

    /** Marks the activity root view as autofill-eligible in normal mode and excluded in incognito. */
    static void configureActivityRoot(View root, boolean incognito) {
        if (root == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        boolean enable = !incognito && VeloConfig.isGoogleAutofillEnabled(root.getContext());
        root.setImportantForAutofill(enable
                ? View.IMPORTANT_FOR_AUTOFILL_YES
                : View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    }

    /** Configures a tab's WebView to participate in Android System / Google Autofill on normal tabs. */
    static void configureWebView(WebView wv, boolean incognito) {
        if (wv == null) {
            return;
        }
        boolean enable = !incognito && VeloConfig.isGoogleAutofillEnabled(wv.getContext());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            wv.setImportantForAutofill(enable
                    ? View.IMPORTANT_FOR_AUTOFILL_YES
                    : View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        try {
            wv.getSettings().setSaveFormData(enable);
        } catch (RuntimeException e) {
            VeloLog.w(TAG, "setSaveFormData", e);
        }
    }

    /** Human-readable status shown in Settings > Tài khoản & bảo mật. */
    static String statusSummary(Context ctx) {
        if (ctx == null) {
            return "";
        }
        if (!VeloConfig.isGoogleAutofillEnabled(ctx)) {
            return "Đang tắt • K34 ưu tiên két mật khẩu cục bộ";
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "Cần Android 8.0 trở lên để dùng Tự động điền hệ thống";
        }
        try {
            AutofillManager afm = ctx.getSystemService(AutofillManager.class);
            if (afm != null && afm.isAutofillSupported() && afm.isEnabled()) {
                return "Đang bật • Dùng dịch vụ Tự động điền của máy (Google)";
            }
        } catch (RuntimeException e) {
            VeloLog.w(TAG, "autofill status check", e);
        }
        return "Chạm để chọn Google làm dịch vụ Tự động điền mặc định";
    }

    /** Opens Android's system Autofill Service chooser so the user can select Google. */
    static void openAutofillServiceSettings(Activity act) {
        if (act == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
                intent.setData(Uri.parse("package:" + act.getPackageName()));
                act.startActivity(intent);
                return;
            } catch (RuntimeException e) {
                VeloLog.w(TAG, "ACTION_REQUEST_SET_AUTOFILL_SERVICE unavailable", e);
            }
        }
        try {
            act.startActivity(new Intent(Settings.ACTION_SYNC_SETTINGS));
            Toast.makeText(act, "Vào Google > Tự động điền để bật Tự động điền với Google",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            VeloLog.w(TAG, "ACTION_SYNC_SETTINGS fallback", e);
            try {
                act.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (RuntimeException e2) {
                VeloLog.w(TAG, "ACTION_SETTINGS fallback", e2);
                Toast.makeText(act, "Không mở được Cài đặt Tự động điền trên máy này",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** Opens Google Password Manager directly inside K34 Browser. */
    static void openGooglePasswordManager(Activity act) {
        if (act == null) {
            return;
        }
        try {
            Intent intent = new Intent(act, VeloBrowserActivity.class);
            intent.setAction(Intent.ACTION_VIEW);
            intent.setData(Uri.parse(GOOGLE_PASSWORDS_URL));
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            act.startActivity(intent);
        } catch (RuntimeException e) {
            VeloLog.w(TAG, "open Google Password Manager failed", e);
            Toast.makeText(act, "Không mở được Trình quản lý mật khẩu Google", Toast.LENGTH_SHORT).show();
        }
    }
}
