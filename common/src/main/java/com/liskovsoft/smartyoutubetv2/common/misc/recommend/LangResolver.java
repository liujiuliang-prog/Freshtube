package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.content.Context;

import com.liskovsoft.sharedutils.locale.LocaleUpdater;
import com.liskovsoft.sharedutils.locale.LocaleUtility;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendTimingData;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves the effective "UI language" code and derives the dynamic defaults for
 * the two lower language layers (video language / subtitle language).
 *
 * <p>Layer model (see Settings → Language/Country):</p>
 * <ol>
 *   <li>UI language — single select, the source of truth. Stored by {@link LocaleUpdater}.
 *       Empty value means "follow system", in which case the real system language is used.</li>
 *   <li>Video language — multi select; default = UI language.</li>
 *   <li>Subtitle language — multi select; default = UI language ∪ video language.</li>
 * </ol>
 *
 * <p>Pure static helpers are Android-free and JVM-unit-testable. The Context-based
 * {@link #uiLanguageCode(Context)} is the single place that reads locale state, so
 * a Korean system locale can never silently override an explicit user choice.</p>
 */
public final class LangResolver {
    private LangResolver() {
    }

    /**
     * The effective UI language as a lowercase ISO 639-1 code, or null when it
     * can't be resolved. Explicit user choice wins; only "follow system" falls
     * back to the device locale.
     */
    public static String uiLanguageCode(Context context) {
        if (context == null) {
            return null;
        }
        try {
            String preferred = new LocaleUpdater(context).getPreferredLanguage();
            String code = RecommendTimingData.normalizeLang(preferred);
            if (code != null) {
                return code; // explicit choice (e.g. zh, en) always wins
            }
            // "Follow system" (empty code): use the real device language.
            return RecommendTimingData.normalizeLang(LocaleUtility.getCurrentLanguage(context));
        } catch (Exception e) {
            // LocaleUtility/LocaleUpdater may be unavailable in some contexts.
            return null;
        }
    }

    /** Pure: default for layer 2 (video language) = UI language alone. */
    public static Set<String> videoDefault(String uiCode) {
        Set<String> result = new LinkedHashSet<>();
        String code = RecommendTimingData.normalizeLang(uiCode);
        if (code != null) {
            result.add(code);
        }
        return result;
    }

    /** Pure: default for layer 3 (subtitle language) = UI language ∪ video languages. */
    public static Set<String> subtitleDefault(String uiCode, Collection<String> videoLangs) {
        Set<String> result = new LinkedHashSet<>(videoDefault(uiCode));
        if (videoLangs != null) {
            for (String lang : videoLangs) {
                String code = RecommendTimingData.normalizeLang(lang);
                if (code != null) {
                    result.add(code);
                }
            }
        }
        return result;
    }

    /** Pure: copy a collection into a stable, normalized set (for cache keys etc). */
    public static Set<String> normalizedSet(Collection<String> langs) {
        Set<String> result = new LinkedHashSet<>();
        if (langs != null) {
            for (String lang : langs) {
                String code = RecommendTimingData.normalizeLang(lang);
                if (code != null) {
                    result.add(code);
                }
            }
        }
        return result;
    }

    /** Pure: stable cache-key fingerprint for a language set. */
    public static String fingerprint(Collection<String> langs) {
        Set<String> normalized = normalizedSet(langs);
        return normalized.isEmpty() ? "" : String.join(",", normalized);
    }
}
