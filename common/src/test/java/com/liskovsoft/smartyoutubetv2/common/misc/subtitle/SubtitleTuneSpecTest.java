package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SubtitleTuneSpecTest {

    @Test
    public void isCustom_acceptsOnlyThreePairedModes() {
        assertFalse(SubtitleTuneSpec.isCustom(SubtitleTuneSpec.COLOR_DEFAULT));
        assertTrue(SubtitleTuneSpec.isCustom(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE));
        assertTrue(SubtitleTuneSpec.isCustom(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK));
        assertTrue(SubtitleTuneSpec.isCustom(SubtitleTuneSpec.COLOR_YELLOW_ON_BLACK));
        assertFalse(SubtitleTuneSpec.isCustom(99));
    }

    @Test
    public void textAndEdgeAndBackgroundAreContrastPaired() {
        // Black text on white background, white outline for 0% opacity legibility.
        assertEquals(0xFF000000, SubtitleTuneSpec.textColor(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE));
        assertEquals(0xFFFFFFFF, SubtitleTuneSpec.edgeColor(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE));
        assertEquals(0xFFFFFFFF, SubtitleTuneSpec.backgroundRgb(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE));

        // White / yellow text on black background with black outline.
        assertEquals(0xFFFFFFFF, SubtitleTuneSpec.textColor(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK));
        assertEquals(0xFF000000, SubtitleTuneSpec.edgeColor(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK));
        assertEquals(0xFF000000, SubtitleTuneSpec.backgroundRgb(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK));

        assertEquals(0xFFFFFF00, SubtitleTuneSpec.textColor(SubtitleTuneSpec.COLOR_YELLOW_ON_BLACK));
        assertEquals(0xFF000000, SubtitleTuneSpec.edgeColor(SubtitleTuneSpec.COLOR_YELLOW_ON_BLACK));
        assertEquals(0xFF000000, SubtitleTuneSpec.backgroundRgb(SubtitleTuneSpec.COLOR_YELLOW_ON_BLACK));
    }

    @Test
    public void backgroundColor_alphaMatchesOpacityPercent() {
        // 0% -> alpha 0 (outline alone keeps text readable); RGB of the paired background is kept.
        assertEquals(0, (SubtitleTuneSpec.backgroundColor(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK, 0) >>> 24) & 0xFF);
        assertEquals(0, (SubtitleTuneSpec.backgroundColor(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE, 0) >>> 24) & 0xFF);

        // 90% -> alpha 230 (0xE6), never a solid 255 slab.
        assertEquals(0xE6000000, SubtitleTuneSpec.backgroundColor(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK, 90));
        assertEquals(0xE6FFFFFF, SubtitleTuneSpec.backgroundColor(SubtitleTuneSpec.COLOR_BLACK_ON_WHITE, 90));

        int alpha50 = (SubtitleTuneSpec.backgroundColor(SubtitleTuneSpec.COLOR_WHITE_ON_BLACK, 50) >>> 24) & 0xFF;
        assertTrue("50% opacity alpha should be near 128", Math.abs(alpha50 - 128) <= 1);
    }

    @Test
    public void clampOpacity_keepsOnlyOfferedSteps() {
        assertEquals(0, SubtitleTuneSpec.clampOpacity(-10));
        assertEquals(25, SubtitleTuneSpec.clampOpacity(25));
        assertEquals(90, SubtitleTuneSpec.clampOpacity(100));
        assertEquals(90, SubtitleTuneSpec.clampOpacity(90));
    }
}
