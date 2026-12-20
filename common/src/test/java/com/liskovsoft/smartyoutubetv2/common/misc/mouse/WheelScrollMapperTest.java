package com.liskovsoft.smartyoutubetv2.common.misc.mouse;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WheelScrollMapperTest {

    @Test
    public void direction_positiveScroll_mapsDown() {
        assertEquals(1, WheelScrollMapper.direction(1.0f));
    }

    @Test
    public void direction_negativeScroll_mapsUp() {
        assertEquals(-1, WheelScrollMapper.direction(-1.0f));
    }

    @Test
    public void direction_deadZone_isIgnored() {
        assertEquals(0, WheelScrollMapper.direction(0f));
        assertEquals(0, WheelScrollMapper.direction(0.1f));
        assertEquals(0, WheelScrollMapper.direction(-0.1f));
    }

    @Test
    public void shouldHandle_firstNotch_alwaysAccepted() {
        assertTrue(WheelScrollMapper.shouldHandle(1000L, 0L, 90L));
    }

    @Test
    public void shouldHandle_withinThrottle_isAbsorbed() {
        assertFalse(WheelScrollMapper.shouldHandle(1050L, 1000L, 90L));
    }

    @Test
    public void shouldHandle_afterThrottle_isAccepted() {
        assertTrue(WheelScrollMapper.shouldHandle(1090L, 1000L, 90L));
    }

    @Test
    public void shouldHandle_clockBackwards_isAccepted() {
        assertTrue(WheelScrollMapper.shouldHandle(900L, 1000L, 90L));
    }

    @Test
    public void clampPosition_withinBounds() {
        assertEquals(5, WheelScrollMapper.clampPosition(5, 10));
        assertEquals(0, WheelScrollMapper.clampPosition(-3, 10));
        assertEquals(10, WheelScrollMapper.clampPosition(99, 10));
        assertEquals(0, WheelScrollMapper.clampPosition(3, 0));
    }

    @Test
    public void nextPosition_movesAndClamps() {
        assertEquals(6, WheelScrollMapper.nextPosition(5, 1, 10));
        assertEquals(4, WheelScrollMapper.nextPosition(5, -1, 10));
        assertEquals(0, WheelScrollMapper.nextPosition(0, -1, 10));
        assertEquals(10, WheelScrollMapper.nextPosition(10, 1, 10));
    }
}
