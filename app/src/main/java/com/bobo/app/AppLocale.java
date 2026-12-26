package com.bobo.app;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

/**
 * In-app language selection (Chinese / English).
 *
 * The choice is kept in memory for the current process only (never persisted),
 * and applied by wrapping the Activity base context with the chosen Locale
 * before resources are loaded. On a fresh launch the system language is used.
 */
public final class AppLocale {

    /** Legacy preferences file name, deleted on startup so old settings never linger. */
    public static final String PREFS = "bobo_prefs";

    public static final String ZH = "zh";
    public static final String EN = "en";

    /** Session-only language choice; null means follow system. Never written to disk. */
    private static volatile String sessionLanguage = null;

    private AppLocale() {
    }

    /** Effective language: in-memory session choice, otherwise system language. */
    public static String currentLanguage(Context context) {
        String session = sessionLanguage;
        if (session != null) {
            return session;
        }
        String system = systemLanguage(context);
        return system != null ? system : EN;
    }

    public static boolean isChinese(Context context) {
        return ZH.equals(currentLanguage(context));
    }

    public static void setLanguage(Context context, String language) {
        sessionLanguage = ZH.equals(language) ? ZH : EN;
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
        String language = sessionLanguage;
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
