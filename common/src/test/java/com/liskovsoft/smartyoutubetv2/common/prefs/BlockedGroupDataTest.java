package com.liskovsoft.smartyoutubetv2.common.prefs;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure unit tests for the row/category title matching used by the
 * "dislike this category" feature. No Android needed.
 */
public class BlockedGroupDataTest {

    @Test
    public void exactMatch() {
        assertTrue(BlockedGroupData.matchesGroupTitle("歌谣曲", "歌谣曲"));
    }

    @Test
    public void caseInsensitive() {
        assertTrue(BlockedGroupData.matchesGroupTitle("Music", "MUSIC"));
        assertTrue(BlockedGroupData.matchesGroupTitle("MUSIC", "music"));
    }

    @Test
    public void trimmed() {
        assertTrue(BlockedGroupData.matchesGroupTitle("  歌谣曲  ", "歌谣曲"));
        assertTrue(BlockedGroupData.matchesGroupTitle("歌谣曲", " 歌谣曲 "));
    }

    @Test
    public void differentTitleNotMatched() {
        assertFalse(BlockedGroupData.matchesGroupTitle("歌谣曲", "歌谣曲精选"));
        assertFalse(BlockedGroupData.matchesGroupTitle("歌谣曲", "最新歌谣曲合集"));
        assertFalse(BlockedGroupData.matchesGroupTitle("Music", "Music Videos"));
    }

    @Test
    public void nullsAndEmpty() {
        assertFalse(BlockedGroupData.matchesGroupTitle(null, "歌谣曲"));
        assertFalse(BlockedGroupData.matchesGroupTitle("歌谣曲", null));
        assertFalse(BlockedGroupData.matchesGroupTitle("", "歌谣曲"));
        assertFalse(BlockedGroupData.matchesGroupTitle("歌谣曲", ""));
        assertFalse(BlockedGroupData.matchesGroupTitle("  ", "歌谣曲"));
    }
}
