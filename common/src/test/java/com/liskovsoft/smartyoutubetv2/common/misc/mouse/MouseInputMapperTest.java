package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

import org.junit.Test;

import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Action;
import static com.liskovsoft.smartyoutubetv2.common.misc.mouse.MouseInputMapper.Button;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MouseInputMapperTest {

    @Test
    public void leftShortIsConfirm() {
        assertEquals(Action.CONFIRM, MouseInputMapper.resolveClick(Button.LEFT, false));
    }

    @Test
    public void leftLongIsMenu() {
        assertEquals(Action.MENU, MouseInputMapper.resolveClick(Button.LEFT, true));
    }

    @Test
    public void rightShortIsBack() {
        assertEquals(Action.BACK, MouseInputMapper.resolveClick(Button.RIGHT, false));
    }

    @Test
    public void rightLongIsHome() {
        assertEquals(Action.HOME, MouseInputMapper.resolveClick(Button.RIGHT, true));
    }

    @Test
    public void middleIsMenuRegardlessOfDuration() {
        assertEquals(Action.MENU, MouseInputMapper.resolveClick(Button.MIDDLE, false));
        assertEquals(Action.MENU, MouseInputMapper.resolveClick(Button.MIDDLE, true));
    }

    @Test
    public void wheelUpIsPageUp() {
        assertEquals(Action.PAGE_UP, MouseInputMapper.resolveWheel(-1.0f));
    }

    @Test
    public void wheelDownIsPageDown() {
        assertEquals(Action.PAGE_DOWN, MouseInputMapper.resolveWheel(1.0f));
    }

    @Test
    public void zeroWheelIsNone() {
        assertEquals(Action.NONE, MouseInputMapper.resolveWheel(0.0f));
    }

    @Test
    public void longPressCapabilityOnlyForLeftAndRight() {
        assertTrue(MouseInputMapper.isLongPressCapable(Button.LEFT));
        assertTrue(MouseInputMapper.isLongPressCapable(Button.RIGHT));
        assertFalse(MouseInputMapper.isLongPressCapable(Button.MIDDLE));
        assertFalse(MouseInputMapper.isLongPressCapable(Button.WHEEL_UP));
    }

    @Test
    public void nullButtonIsNone() {
        assertEquals(Action.NONE, MouseInputMapper.resolveClick(null, false));
    }

    @Test
    public void normalizeWheelUpDownAndDeadZone() {
        assertEquals(-1, MouseInputMapper.normalizeWheel(-1.0f));
        assertEquals(1, MouseInputMapper.normalizeWheel(0.5f));
        assertEquals(0, MouseInputMapper.normalizeWheel(0.05f)); // high-res noise
        assertEquals(0, MouseInputMapper.normalizeWheel(0.0f));
    }

    @Test
    public void normalizedWheelResolvesToPageActions() {
        assertEquals(Action.PAGE_UP, MouseInputMapper.resolveWheel(MouseInputMapper.normalizeWheel(-1.0f)));
        assertEquals(Action.PAGE_DOWN, MouseInputMapper.resolveWheel(MouseInputMapper.normalizeWheel(1.0f)));
    }

    @Test
    public void oneNotchIsExactlyOneRowRegardlessOfMagnitude() {
        // v34.12: one physical notch must move exactly one row, never more.
        // A large delta (high-res / fast scroll) is still clamped to a single step.
        assertEquals(1, MouseInputMapper.normalizeWheel(0.5f));
        assertEquals(1, MouseInputMapper.normalizeWheel(3.0f));
        assertEquals(1, MouseInputMapper.normalizeWheel(120.0f));
        assertEquals(Action.PAGE_DOWN, MouseInputMapper.resolveWheel(MouseInputMapper.normalizeWheel(120.0f)));
        assertEquals(-1, MouseInputMapper.normalizeWheel(-3.0f));
        assertEquals(Action.PAGE_UP, MouseInputMapper.resolveWheel(MouseInputMapper.normalizeWheel(-3.0f)));
    }

    @Test
    public void wheelScrollsContentOneRowPerNotch() {
        // v34.13: PC-web semantics — one notch scrolls exactly one row's worth
        // of pixels, in the scroll direction, regardless of raw delta magnitude.
        assertEquals(200, MouseInputMapper.scrollPixelsPerNotch(1.0f, 200));   // down
        assertEquals(-200, MouseInputMapper.scrollPixelsPerNotch(-1.0f, 200));  // up
        assertEquals(200, MouseInputMapper.scrollPixelsPerNotch(120.0f, 200));  // clamp big delta
        assertEquals(200, MouseInputMapper.scrollPixelsPerNotch(0.5f, 200));    // small positive
    }

    @Test
    public void wheelScrollDeadZoneAndInvalidRow() {
        assertEquals(0, MouseInputMapper.scrollPixelsPerNotch(0.05f, 200));    // noise -> no scroll
        assertEquals(0, MouseInputMapper.scrollPixelsPerNotch(1.0f, 0));       // no row height
        assertEquals(0, MouseInputMapper.scrollPixelsPerNotch(1.0f, -5));      // invalid row height
    }

    @Test
    public void singleClickConfirmIsDeferredForFocusSettling() {
        // v34.14: the OK for a LEFT click must be deferred (controller re-focuses
        // at the click point before dispatching) so ONE click selects+confirms.
        // A non-positive delay means the old "first click only selects" bug.
        assertTrue(MouseInputMapper.CONFIRM_DELAY_MS > 0);
        // Keep it responsive: must stay well under the long-press threshold.
        assertTrue(MouseInputMapper.CONFIRM_DELAY_MS < MouseInputMapper.LONG_PRESS_TIMEOUT_MS);
        assertEquals(Action.CONFIRM, MouseInputMapper.resolveClick(Button.LEFT, false));
    }

    @Test
    public void fullRemoteReplacementMapping() {
        // The mouse is a complete remote substitute (except power on/off).
        assertEquals(Action.CONFIRM, MouseInputMapper.resolveClick(Button.LEFT, false)); // OK
        assertEquals(Action.MENU, MouseInputMapper.resolveClick(Button.LEFT, true));
        assertEquals(Action.BACK, MouseInputMapper.resolveClick(Button.RIGHT, false));
        assertEquals(Action.HOME, MouseInputMapper.resolveClick(Button.RIGHT, true));
        assertEquals(Action.MENU, MouseInputMapper.resolveClick(Button.MIDDLE, false));
    }
}
