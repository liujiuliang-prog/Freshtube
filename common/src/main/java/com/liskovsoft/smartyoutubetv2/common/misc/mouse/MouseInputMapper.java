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
 * - WHEEL up     -> PAGE_UP   (one notch = one row)
 * - WHEEL down   -> PAGE_DOWN (one notch = one row)
 *
 * Note: hover focus-follow was removed in v34.12 (it jittered the Home screen).
 * Focus now moves only by wheel, or is set at the instant of a click.
 */
public final class MouseInputMapper {
    /** Long-press threshold in milliseconds (Android TV convention). */
    public static final long LONG_PRESS_TIMEOUT_MS = 500L;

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

    /** True if this button needs short-press vs long-press disambiguation. */
    public static boolean isLongPressCapable(Button button) {
        return button == Button.LEFT || button == Button.RIGHT;
    }
}
