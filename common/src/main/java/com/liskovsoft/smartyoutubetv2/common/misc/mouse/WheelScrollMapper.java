package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

/**
 * Freshtube content-area mouse wheel mapping (pure JVM, no Android deps).
 *
 * <p>Scope is intentionally narrow: this only decides how a wheel notch on a
 * video-cover (content) grid maps to a single row move. Everything else about
 * the mouse — left click = OK, right click = Back, the left sidebar wheel,
 * playback wheel = volume — is left exactly as SmartTube ships it.</p>
 *
 * <p>Why a row move instead of pixel scroll: Leanback's GridLayoutManager runs
 * with {@code FOCUS_SCROLL_ALIGNED}, so a raw {@code scrollBy()} that leaves the
 * focus untouched is pulled right back on the next layout pass ("bounce").
 * Advancing one row with setSelectedPosition (same path the remote uses) is
 * stable, respects row spans and boundaries, and never bounces.</p>
 */
public final class WheelScrollMapper {
    /** One physical notch may emit several ACTION_SCROLL events; absorb extras. */
    public static final long DEFAULT_THROTTLE_MS = 90L;

    /** Ignore tiny fractional deltas from high-resolution / trackpad wheels. */
    private static final float DEAD_ZONE = 0.15f;

    private WheelScrollMapper() {
    }

    /**
     * Normalize a raw AXIS_VSCROLL into a row direction.
     *
     * @param vscroll raw {@code MotionEvent.AXIS_VSCROLL} value
     * @return +1 = one row down, -1 = one row up, 0 = inside the dead zone
     */
    public static int direction(float vscroll) {
        if (vscroll > DEAD_ZONE) {
            return 1;
        }
        if (vscroll < -DEAD_ZONE) {
            return -1;
        }
        return 0;
    }

    /**
     * Time-based throttle. A single physical wheel notch can produce a burst of
     * ACTION_SCROLL events; only the first one within a window should move focus.
     */
    public static boolean shouldHandle(long nowMs, long lastMs, long throttleMs) {
        if (lastMs <= 0) {
            return true;
        }
        long delta = nowMs - lastMs;
        return delta >= throttleMs || delta < 0;
    }

    /** Clamp a selected position to [0, max]. */
    public static int clampPosition(int position, int max) {
        if (max <= 0) {
            return 0;
        }
        if (position < 0) {
            return 0;
        }
        return Math.min(position, max);
    }

    /** Advance one row (dir = +1 down / -1 up), clamped to [0, max]. */
    public static int nextPosition(int current, int dir, int max) {
        return clampPosition(current + dir, max);
    }
}
