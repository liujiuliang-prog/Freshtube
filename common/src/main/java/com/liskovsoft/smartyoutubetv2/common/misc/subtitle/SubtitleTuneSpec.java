package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

/**
 * Freshtube v34.27: subtitle appearance tuning spec.
 *
 * <p>Pure Java (no Android resource/Context dependency) so the color pairing and
 * background opacity math can be unit tested on the JVM. Text color, contrast
 * background RGB and contrast outline are paired automatically to guarantee
 * readability: black text on white, white/yellow text on black. Background
 * opacity is expressed as a percentage of opaque background (0 / 25 / 50 / 75 /
 * 90), so 0% keeps only the contrast outline and 90% stays short of a solid
 * slab.</p>
 */
public final class SubtitleTuneSpec {
    /** Follow the legacy SubtitleStyle preset (no custom tuning applied). */
    public static final int COLOR_DEFAULT = -1;
    public static final int COLOR_BLACK_ON_WHITE = 0;
    public static final int COLOR_WHITE_ON_BLACK = 1;
    public static final int COLOR_YELLOW_ON_BLACK = 2;

    public static final int[] BG_OPACITY_PERCENTS = {0, 25, 50, 75, 90};
    public static final int BG_OPACITY_DEFAULT = 50;

    private static final int ARGB_BLACK = 0xFF000000;
    private static final int ARGB_WHITE = 0xFFFFFFFF;
    private static final int ARGB_YELLOW = 0xFFFFFF00;

    private SubtitleTuneSpec() {
    }

    public static boolean isCustom(int colorMode) {
        return colorMode == COLOR_BLACK_ON_WHITE
                || colorMode == COLOR_WHITE_ON_BLACK
                || colorMode == COLOR_YELLOW_ON_BLACK;
    }

    /** Foreground (text) ARGB for the given color mode. */
    public static int textColor(int colorMode) {
        switch (colorMode) {
            case COLOR_BLACK_ON_WHITE:
                return ARGB_BLACK;
            case COLOR_YELLOW_ON_BLACK:
                return ARGB_YELLOW;
            case COLOR_WHITE_ON_BLACK:
            default:
                return ARGB_WHITE;
        }
    }

    /** Contrast outline ARGB: opposite of the text so 0% background stays legible. */
    public static int edgeColor(int colorMode) {
        return colorMode == COLOR_BLACK_ON_WHITE ? ARGB_WHITE : ARGB_BLACK;
    }

    /** Contrast background RGB (opaque alpha) paired with the text color. */
    public static int backgroundRgb(int colorMode) {
        return colorMode == COLOR_BLACK_ON_WHITE ? ARGB_WHITE : ARGB_BLACK;
    }

    /** Background ARGB with alpha derived from opacity percent (0..90 -> 0..230). */
    public static int backgroundColor(int colorMode, int opacityPercent) {
        int pct = clampOpacity(opacityPercent);
        int alpha = Math.round(pct / 100f * 255f);
        int rgb = backgroundRgb(colorMode);
        return (alpha << 24) | (rgb & 0x00FFFFFF);
    }

    public static int clampOpacity(int opacityPercent) {
        if (opacityPercent <= 0) {
            return 0;
        }
        if (opacityPercent >= 90) {
            return 90;
        }
        return opacityPercent;
    }
}
