package com.bobo.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

/**
 * In-app language selection (Chinese / English).
 *
 * The choice is stored in SharedPreferences and applied by wrapping the Activity
 * base context with the chosen Locale before resources are loaded. Switching the
 * language recreates the Activity so every resource string is resolved again.
 */
public final class AppLocale {

    public static final String PREFS = "bobo_prefs";
    private static final String KEY_LANGUAGE = "language";

    public static final String ZH = "zh";
    public static final String EN = "en";

    private AppLocale() {
    }

    /** Explicit stored language, or null when following the system language. */
    public static String storedLanguage(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String value = prefs.getString(KEY_LANGUAGE, null);
        if (ZH.equals(value) || EN.equals(value)) {
            return value;
        }
        return null;
    }

    /** Effective language on a context that has already been wrapped. */
    public static String currentLanguage(Context context) {
        String stored = storedLanguage(context);
        if (stored != null) {
            return stored;
        }
        String system = systemLanguage(context);
        return system != null ? system : EN;
    }

    public static boolean isChinese(Context context) {
        return ZH.equals(currentLanguage(context));
    }

    public static void setLanguage(Context context, String language) {
        String value = ZH.equals(language) ? ZH : EN;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LANGUAGE, value).apply();
    }

    private static String systemLanguage(Context context) {
        Resources res = context.getResources();
        Configuration cfg = res.getConfiguration();
        Locale locale;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            LocaleList list = cfg.getLocales();
            locale = list.isEmpty() ? Locale.getDefault() : list.get(0);
        } else {
            locale = cfg.locale != null ? cfg.locale : Locale.getDefault();
        }
        String lang = locale.getLanguage();
        return (lang != null && lang.toLowerCase(Locale.US).startsWith("zh")) ? ZH : EN;
    }

    /** Wraps a base context so that resources resolve in the chosen language. */
    public static Context wrap(Context base) {
        String language = storedLanguage(base);
        if (language == null) {
            language = systemLanguage(base);
        }
        Locale locale = ZH.equals(language) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
        Locale.setDefault(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(new LocaleList(locale));
        } else {
            config.setLocale(locale);
        }
        return base.createConfigurationContext(config);
    }
}
