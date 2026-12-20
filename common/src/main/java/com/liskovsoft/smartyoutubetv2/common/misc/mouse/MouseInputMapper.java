package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

/**
 * Freshtube mouse input mapping (pure JVM, no Android deps).
 *
 * Maps a physical mouse action to a semantic TV action. Kept free of Android
 * references so the mapping can be unit-tested with plain javac + JUnit.
 *
 * Goal: a mouse can fully replace the remote (except power on/off).
 *
 * Mapping confirmed with the user:
 * - LEFT  short  -> CONFIRM (OK / DPAD_CENTER)
 * - LEFT  long   -> MENU
 * - RIGHT short  -> BACK
 * - RIGHT long   -> HOME
 * - MIDDLE short -> MENU
 * - WHEEL up/down -> scroll the content list by exactly one row. Unlike DPAD
 *                   navigation, this leaves the pointer/focus highlight in place
 *                   (PC-web semantics), so the wheel no longer "moves the cursor".
 *
 * Note: hover focus-follow was removed in v34.12 (it jittered the Home screen).
 * In v34.13 the wheel no longer dispatches DPAD_UP/DOWN (which moved the focus
 * highlight and dragged content along with it -> jitter). It now scrolls the
 * content container directly, one row per notch, with the cursor staying put.
 * In v34.14 a LEFT click defers the OK by {@link #CONFIRM_DELAY_MS} and re-asserts
 * focus at the click point, so ONE click selects and confirms. Previously the
 * first click only selected: Leanback consumed the DPAD_CENTER while the focus
 * transition triggered by focusAt() was still in flight.
 */
public final class MouseInputMapper {
    /** Long-press threshold in milliseconds (Android TV convention). */
    public static final long LONG_PRESS_TIMEOUT_MS = 500L;

    /**
     * v34.14: delay before dispatching OK after a LEFT click. Gives Leanback a
     * moment to settle the focus transition started at press time, so a single
     * click both selects and confirms instead of needing a second click.
     */
    public static final long CONFIRM_DELAY_MS = 100L;

    public enum Button {
        LEFT, RIGHT, MIDDLE, WHEEL_UP, WHEEL_DOWN
    }

    public enum Action {
        CONFIRM, BACK, HOME, MENU, PAGE_UP, PAGE_DOWN, NONE
    }

    private MouseInputMapper() {
    }

    /**
     * Resolve the action for a click-type button given whether it was a long press.
     *
     * @param button  the physical button
     * @param longPress true if the press duration reached {@link #LONG_PRESS_TIMEOUT_MS}
     * @return the semantic action
     */
    public static Action resolveClick(Button button, boolean longPress) {
        if (button == null) {
            return Action.NONE;
        }
        switch (button) {
            case LEFT:
                return longPress ? Action.MENU : Action.CONFIRM;
            case RIGHT:
                return longPress ? Action.HOME : Action.BACK;
            case MIDDLE:
                return Action.MENU;
            default:
                // Wheel buttons are not click-resolved here.
                return Action.NONE;
        }
    }

    /**
     * Resolve the action for a wheel scroll.
     *
     * Note: Android reports wheel-down as a POSITIVE VScroll value and wheel-up
     * as NEGATIVE (see MotionEvent.AXIS_VSCROLL convention). Some TV boxes invert
     * this, so the controller normalizes via {@link #normalizeWheel(float)} first.
     *
     * @param scrollDelta positive value = scroll down, negative = scroll up
     * @return PAGE_UP / PAGE_DOWN
     */
    public static Action resolveWheel(float scrollDelta) {
        if (scrollDelta > 0.0f) {
            return Action.PAGE_DOWN;
        }
        if (scrollDelta < 0.0f) {
            return Action.PAGE_UP;
        }
        return Action.NONE;
    }

    /**
     * Normalize a wheel delta to a stable +/-1 signal, dead-zone included.
     * Some high-resolution mice emit fractional values; a small threshold
     * prevents a single physical notch from firing multiple times.
     *
     * @param delta raw AXIS_VSCROLL (or AXIS_X for inverted devices)
     * @return -1 (up), +1 (down), or 0 (ignore)
     */
    public static int normalizeWheel(float delta) {
        final float deadZone = 0.15f;
        if (delta > deadZone) {
            return 1;
        }
        if (delta < -deadZone) {
            return -1;
        }
        return 0;
    }

    /**
     * Freshtube v34.13: PC-web wheel semantics.
     * One physical notch scrolls the content by exactly one row, in pixels.
     * A larger raw delta (high-res / fast scroll) is still clamped to one row,
     * so the cursor/focus never jumps multiple rows at once.
     *
     * @param rawDelta    raw AXIS_VSCROLL value
     * @param rowHeightPx height of one row in the scrollable content, in pixels
     * @return signed scroll distance in pixels (negative = scroll up, positive = down)
     */
    public static int scrollPixelsPerNotch(float rawDelta, int rowHeightPx) {
        int dir = normalizeWheel(rawDelta);
        if (dir == 0 || rowHeightPx <= 0) {
            return 0;
        }
        return dir * rowHeightPx;
    }

    /** True if this button needs short-press vs long-press disambiguation. */
    public static boolean isLongPressCapable(Button button) {
        return button == Button.LEFT || button == Button.RIGHT;
    }
}
