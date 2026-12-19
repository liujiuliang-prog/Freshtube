package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SmartTube-JL local recommendation timing rules (P2).
 *
 * Two rules, both fully local (no network / no AI / no key):
 *  1. Freshness ("appreciation period"): a video older than N days since
 *     publication is no longer recommended. Publication age is derived from
 *     {@link MediaItem#getPublishedDate()} (unix ms) when present, otherwise
 *     parsed from the localized relative-time text in
 *     {@link MediaItem#getProductionDate()} (e.g. "3 days ago" / "3天前" / "3日前").
 *     If the age cannot be determined, the video is kept (conservative: never
 *     drop on unknown data).
 *  2. Sleep content at night only: videos whose title/author looks like sleep
 *     content (助眠 / 入睡 / sleep / white noise / ASMR ...) are recommended only
 *     during the configured night window (default 21:00–07:00), which may span
 *     midnight.
 *
 * All parameters are persisted via {@link AppPrefs} with sensible defaults and
 * can be changed later from a settings UI without touching the filter logic.
 */
public class RecommendTimingData {
    // Prefs keys (global rules, not profile-scoped)
    private static final String KEY_FRESHNESS_ENABLED = "recommend_freshness_enabled";
    private static final String KEY_APPRECIATION_DAYS = "recommend_appreciation_days";
    private static final String KEY_SLEEP_NIGHT_ENABLED = "recommend_sleep_night_enabled";
    private static final String KEY_NIGHT_START = "recommend_night_start_hour";
    private static final String KEY_NIGHT_END = "recommend_night_end_hour";
    private static final String KEY_SLEEP_KEYWORDS = "recommend_sleep_keywords";
    private static final String KEY_LANG_FILTER_ENABLED = "recommend_lang_filter_enabled";

    private static final boolean DEFAULT_FRESHNESS_ENABLED = true;
    private static final int DEFAULT_APPRECIATION_DAYS = 30;
    private static final boolean DEFAULT_SLEEP_NIGHT_ENABLED = true;
    private static final int DEFAULT_NIGHT_START = 21;
    private static final int DEFAULT_NIGHT_END = 7;
    private static final boolean DEFAULT_LANG_FILTER_ENABLED = true;

    private static final String[] DEFAULT_SLEEP_KEYWORDS = {
            "助眠", "入睡", "睡眠", "失眠", "催眠", "白噪音", "白噪声", "安眠", "睡前",
            "asmr", "sleep", "insomnia", "white noise", "lullaby", "bedtime",
            "falling asleep", "sleep music", "deep sleep"
    };

    private static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;

    /** number + unit, unit is latin letters or CJK/kana (e.g. "3 days", "5小时前", "1か月前"). */
    private static final Pattern NUM_UNIT =
            Pattern.compile("(\\d+)\\s*([a-zA-Z]+|[\\u4e00-\\u9fff\\u3040-\\u30ff]+)");

    @SuppressLint("StaticFieldLeak")
    private static RecommendTimingData sInstance;
    private final AppPrefs mPrefs;

    private RecommendTimingData(Context context) {
        mPrefs = AppPrefs.instance(context.getApplicationContext());
    }

    public static synchronized RecommendTimingData instance(Context context) {
        if (sInstance == null) {
            sInstance = new RecommendTimingData(context);
        }
        return sInstance;
    }

    // ---- Configuration (persisted) ----

    public boolean isFreshnessEnabled() {
        return mPrefs.getBoolean(KEY_FRESHNESS_ENABLED, DEFAULT_FRESHNESS_ENABLED);
    }

    public void setFreshnessEnabled(boolean enabled) {
        mPrefs.putBoolean(KEY_FRESHNESS_ENABLED, enabled);
    }

    public int getAppreciationDays() {
        int days = mPrefs.getInt(KEY_APPRECIATION_DAYS, DEFAULT_APPRECIATION_DAYS);
        return days > 0 ? days : DEFAULT_APPRECIATION_DAYS;
    }

    public void setAppreciationDays(int days) {
        mPrefs.putInt(KEY_APPRECIATION_DAYS, days > 0 ? days : DEFAULT_APPRECIATION_DAYS);
    }

    public boolean isSleepNightEnabled() {
        return mPrefs.getBoolean(KEY_SLEEP_NIGHT_ENABLED, DEFAULT_SLEEP_NIGHT_ENABLED);
    }

    public void setSleepNightEnabled(boolean enabled) {
        mPrefs.putBoolean(KEY_SLEEP_NIGHT_ENABLED, enabled);
    }

    public int getNightStartHour() {
        return normalizeHour(mPrefs.getInt(KEY_NIGHT_START, DEFAULT_NIGHT_START));
    }

    public void setNightStartHour(int hour) {
        mPrefs.putInt(KEY_NIGHT_START, normalizeHour(hour));
    }

    public int getNightEndHour() {
        return normalizeHour(mPrefs.getInt(KEY_NIGHT_END, DEFAULT_NIGHT_END));
    }

    public void setNightEndHour(int hour) {
        mPrefs.putInt(KEY_NIGHT_END, normalizeHour(hour));
    }

    public List<String> getSleepKeywords() {
        List<String> stored = Helpers.parseList(Helpers.splitData(mPrefs.getString(KEY_SLEEP_KEYWORDS, null)),
                0, Helpers::parseStr);
        return stored.isEmpty() ? new ArrayList<>(Arrays.asList(DEFAULT_SLEEP_KEYWORDS)) : stored;
    }

    public void setSleepKeywords(List<String> keywords) {
        mPrefs.putString(KEY_SLEEP_KEYWORDS, Helpers.mergeData(keywords, null));
    }

    public boolean isLangFilterEnabled() {
        return mPrefs.getBoolean(KEY_LANG_FILTER_ENABLED, DEFAULT_LANG_FILTER_ENABLED);
    }

    public void setLangFilterEnabled(boolean enabled) {
        mPrefs.putBoolean(KEY_LANG_FILTER_ENABLED, enabled);
    }

    // ---- Runtime decisions ----

    /** True when the given video is older than the appreciation period. */
    public boolean isExpired(MediaItem item) {
        int ageDays = publishedAgeDays(item);
        return ageDays >= 0 && ageDays > getAppreciationDays();
    }

    /** True when a sleep-content video is being evaluated outside the night window. */
    public boolean isSleepOutsideNight(MediaItem item) {
        String title = item.getTitle();
        String author = item.getAuthor();
        String text = (title != null ? title : "") + " " + (author != null ? author : "");
        return containsSleepKeyword(text) && !isNightNow();
    }

    public boolean isNightNow() {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return isNightHour(hour, getNightStartHour(), getNightEndHour());
    }

    /**
     * True when a video's title language clearly differs from the user's preferred language.
     * Conservative: unknown / ambiguous titles are kept (see isLanguageAllowed).
     */
    public boolean isLanguageMismatch(MediaItem item, String userLang) {
        if (item == null) {
            return false;
        }
        return !isLanguageAllowed(item.getTitle(), userLang);
    }

    private int publishedAgeDays(MediaItem item) {
        if (item == null) {
            return -1;
        }
        long publishedMs = item.getPublishedDate();
        if (publishedMs > 0) {
            long age = System.currentTimeMillis() - publishedMs;
            if (age >= 0) {
                return (int) (age / ONE_DAY_MS);
            }
        }
        return parseRelativeAgeDays(item.getProductionDate());
    }

    private boolean containsSleepKeyword(String text) {
        return containsSleepKeyword(text, getSleepKeywords());
    }

    // ---- Static helpers (pure, unit-test friendly) ----

    /**
     * Parse a localized relative-time text into whole days since publication.
     * Supports English ("3 days ago", "2 weeks ago"), Chinese ("3天前", "1个月前")
     * and Japanese ("3日前", "1か月前") forms. Returns -1 when unknown (caller
     * should keep the video).
     */
    public static int parseRelativeAgeDays(String text) {
        if (Helpers.allNulls(text) || text.trim().isEmpty()) {
            return -1;
        }
        String lower = text.toLowerCase(Locale.ROOT).trim();

        // Same-day / yesterday specials (no number present).
        if (lower.contains("just now") || lower.contains("today") || lower.contains("今天")
                || lower.contains("今日") || lower.contains("刚刚")) {
            return 0;
        }
        if (lower.contains("yesterday") || lower.contains("昨天")) {
            return 1;
        }

        Matcher m = NUM_UNIT.matcher(lower);
        while (m.find()) {
            int num;
            try {
                num = Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            String unit = m.group(2);
            int days = unitToDays(unit, num);
            if (days >= 0) {
                return days;
            }
        }
        return -1;
    }

    /** Map a unit token to days; returns -1 for an unrecognized unit. */
    private static int unitToDays(String unit, int num) {
        if (unit.contains("second") || unit.contains("秒")) {
            return 0;
        }
        if (unit.contains("minute") || unit.contains("分钟") || unit.contains("分")) {
            return 0;
        }
        if (unit.contains("hour") || unit.contains("小时") || unit.contains("時間")
                || unit.contains("时间")) {
            return 0;
        }
        if (unit.contains("day") || unit.contains("天") || unit.contains("日")) {
            return num;
        }
        if (unit.contains("week") || unit.contains("周") || unit.contains("星期")
                || unit.contains("週")) {
            return num * 7;
        }
        if (unit.contains("month") || unit.contains("个月") || unit.contains("月")
                || unit.contains("か月") || unit.contains("ヶ月")) {
            return num * 30;
        }
        if (unit.contains("year") || unit.contains("年")) {
            return num * 365;
        }
        return -1;
    }

    /** Case-insensitive keyword match against title/author text. */
    public static boolean containsSleepKeyword(String text, List<String> keywords) {
        if (Helpers.allNulls(text) || keywords == null || keywords.isEmpty()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (!Helpers.allNulls(kw) && !kw.trim().isEmpty()
                    && lower.contains(kw.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether hour is inside the night window. Handles windows spanning midnight
     * (e.g. start=21, end=7). If start==end the window is treated as full day.
     */
    /**
     * Guess the language of a video title from its script (Unicode blocks). This is a
     * deliberately conservative heuristic used only for home-feed filtering, since the
     * feed API carries no language field (audio/subtitle language needs a separate
     * VideoInfo request per video, which is too costly at render time).
     *
     * <p>Returns ISO 639-1-ish codes: "ja" (kana present), "ko" (Hangul), "zh" (Han
     * without kana), "latin" (Latin letters only), or null when there is no usable
     * signal (empty / digits / symbols only).</p>
     */
    public static String detectLanguageFromTitle(String title) {
        if (Helpers.allNulls(title)) {
            return null;
        }
        boolean han = false, kana = false, hangul = false, latin = false;
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (c >= 0x3040 && c <= 0x30ff) {
                kana = true;                       // Hiragana + Katakana
            } else if (c >= 0xac00 && c <= 0xd7af || c >= 0x1100 && c <= 0x11ff) {
                hangul = true;                     // Hangul syllables + Jamo
            } else if (c >= 0x4e00 && c <= 0x9fff || c >= 0x3400 && c <= 0x4dbf) {
                han = true;                        // CJK Unified Ideographs (+ ext A)
            } else if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') {
                latin = true;
            }
        }
        // Kana is the strongest signal: Japanese always contains kana; Han-only may be zh or ja.
        if (kana) {
            return "ja";
        }
        if (hangul) {
            return "ko";
        }
        if (han) {
            return "zh";
        }
        if (latin) {
            return "latin";
        }
        return null; // no usable signal
    }

    /**
     * Whether a title's language is acceptable for the user. Conservative on purpose:
     * - unknown title language (null) -> keep
     * - no/empty user language -> keep
     * - Latin-script title -> keep for any Latin-script user language (can't tell en/de/fr apart)
     * - Han title -> keep for Japanese users too (Japanese uses Han; only kana is decisive)
     * - otherwise keep only when the detected code matches the user language.
     */
    public static boolean isLanguageAllowed(String title, String userLang) {
        String detected = detectLanguageFromTitle(title);
        if (detected == null) {
            return true;
        }
        String lang = normalizeLang(userLang);
        if (lang == null) {
            return true;
        }
        if ("latin".equals(detected)) {
            // Latin alphabet is shared by many languages; never filter on it.
            return true;
        }
        if ("zh".equals(detected) && "ja".equals(lang)) {
            // Japanese titles may be Han-only; keep for Japanese users.
            return true;
        }
        return detected.equals(lang);
    }

    /** Normalize a locale/language string to a lowercase ISO 639-1 two-letter code. */
    public static String normalizeLang(String lang) {
        if (Helpers.allNulls(lang)) {
            return null;
        }
        String s = lang.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (s.isEmpty() || "und".equals(s)) {
            return null;
        }
        int dash = s.indexOf('-');
        String code = dash > 0 ? s.substring(0, dash) : s;
        return code.length() >= 2 ? code.substring(0, 2) : null;
    }

    /**
     * Whether a video should be treated as "already watched" when the user presses
     * "Not interested". Mirrors VideoGroup.isWatchedSuggestion: a video is considered
     * watched when it was mostly played through (&gt; 95%) or when it was opened and
     * closed immediately (exactly 10%, matching Video.MIN_WATCHED_PERCENT).
     *
     * <p>Static and Android-free so it can be unit-tested on the JVM. When true, the
     * caller should mark the video as watched &amp; remove it from the feed WITHOUT
     * adding a filter word (watching is not disliking). When false, the video was not
     * watched, so "Not interested" is a genuine dislike and a filter word is added.</p>
     */
    public static boolean isAlreadyWatched(float percentWatched) {
        final float minWatchedPercent = 10f; // Video.MIN_WATCHED_PERCENT
        return percentWatched > 95f || percentWatched == minWatchedPercent;
    }

    public static boolean isNightHour(int hour, int start, int end) {
        int h = normalizeHour(hour);
        int s = normalizeHour(start);
        int e = normalizeHour(end);
        if (s == e) {
            return true;
        }
        if (s < e) {
            return h >= s && h < e;
        }
        return h >= s || h < e; // spans midnight
    }

    private static int normalizeHour(int hour) {
        if (hour < 0) {
            return 0;
        }
        return hour > 23 ? 23 : hour;
    }
}
