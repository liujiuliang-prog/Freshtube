package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

/**
 * Pure helpers for building the human-readable label shown on the
 * "Block this kind of video" menu button. Kept free of Android dependencies
 * so the truncation/cleanup rules can be unit-tested on the JVM.
 */
public final class TopicLabelUtil {
    private static final int MAX_PREVIEW_CHARS = 18;

    private TopicLabelUtil() {
    }

    /**
     * Build a short preview of the blocking keyword from a video title.
     * The preview is only a hint of what "this kind" refers to; the user
     * still edits the real keyword in the confirm dialog.
     *
     * <p>Strips common leading noise such as bracketed tags and "【】" markers,
     * then truncates to {@link #MAX_PREVIEW_CHARS} characters with an ellipsis.</p>
     */
    public static String preview(String title) {
        if (title == null) {
            return "";
        }
        String s = title.trim();
        if (s.isEmpty()) {
            return "";
        }
        // Drop a single leading bracketed tag, e.g. 【官方MV】 or [4K].
        s = stripLeadingBracket(s).trim();
        if (s.length() > MAX_PREVIEW_CHARS) {
            s = s.substring(0, MAX_PREVIEW_CHARS).trim() + "…";
        }
        return s;
    }

    private static String stripLeadingBracket(String s) {
        char first = s.charAt(0);
        char open;
        char close;
        switch (first) {
            case '[': open = '['; close = ']'; break;
            case '【': open = '【'; close = '】'; break;
            case '(': open = '('; close = ')'; break;
            case '（': open = '（'; close = '）'; break;
            default: return s;
        }
        int end = s.indexOf(close);
        if (end > 0 && end < s.length() - 1) {
            return s.substring(end + 1);
        }
        return s;
    }
}
