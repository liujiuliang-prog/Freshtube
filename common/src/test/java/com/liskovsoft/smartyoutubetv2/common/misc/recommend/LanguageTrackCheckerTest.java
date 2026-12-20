package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM tests for the hybrid language gate. No Android needed.
 */
public class LanguageTrackCheckerTest {

    @Test
    public void quickDecision_noLanguages_allows() {
        assertTrue(LanguageTrackChecker.quickDecision("こんにちは世界", false,
                Collections.<String>emptyList()) == LanguageTrackChecker.ALLOW);
    }

    @Test
    public void quickDecision_musicAlwaysAllowed() {
        assertTrue(LanguageTrackChecker.quickDecision("完全不懂的外语歌", true,
                Collections.singletonList("zh")) == LanguageTrackChecker.ALLOW);
    }

    @Test
    public void quickDecision_japaneseTitleForChineseUser_blocked() {
        assertTrue(LanguageTrackChecker.quickDecision("日本語のタイトルです", false,
                Collections.singletonList("zh")) == LanguageTrackChecker.BLOCK);
    }

    @Test
    public void quickDecision_japaneseTitleForJapaneseUser_allowed() {
        assertTrue(LanguageTrackChecker.quickDecision("日本語のタイトルです", false,
                Collections.singletonList("ja")) == LanguageTrackChecker.ALLOW);
    }

    @Test
    public void quickDecision_chineseTitleForJapaneseUser_allowed() {
        // Han-only titles may be Japanese; mirror isLanguageAllowed.
        assertTrue(LanguageTrackChecker.quickDecision("中文标题测试", false,
                Collections.singletonList("ja")) == LanguageTrackChecker.ALLOW);
    }

    @Test
    public void quickDecision_latinTitleIsUnknown() {
        assertTrue(LanguageTrackChecker.quickDecision("English Title Here", false,
                Collections.singletonList("zh")) == LanguageTrackChecker.UNKNOWN);
    }

    @Test
    public void quickDecision_noSignalIsUnknown() {
        assertTrue(LanguageTrackChecker.quickDecision("12345 !!!", false,
                Collections.singletonList("zh")) == LanguageTrackChecker.UNKNOWN);
    }

    @Test
    public void subtitlesSupport_matchingLanguage() {
        List<MediaSubtitle> subs = Arrays.asList(
                sub("en", false), sub("zh", false));
        assertTrue(LanguageTrackChecker.subtitlesSupport(subs, Collections.singletonList("zh")));
    }

    @Test
    public void subtitlesSupport_translatableCounts() {
        // Auto-translatable track covers auto-translated subtitles.
        List<MediaSubtitle> subs = Collections.singletonList(sub("en", true));
        assertTrue(LanguageTrackChecker.subtitlesSupport(subs, Collections.singletonList("zh")));
    }

    @Test
    public void subtitlesSupport_noMatch() {
        List<MediaSubtitle> subs = Arrays.asList(sub("en", false), sub("fr", false));
        assertFalse(LanguageTrackChecker.subtitlesSupport(subs, Collections.singletonList("zh")));
    }

    @Test
    public void subtitlesSupport_empty() {
        assertFalse(LanguageTrackChecker.subtitlesSupport(
                Collections.<MediaSubtitle>emptyList(), Collections.singletonList("zh")));
        assertFalse(LanguageTrackChecker.subtitlesSupport(
                Collections.singletonList(sub("zh", false)), Collections.<String>emptyList()));
    }

    // --- minimal MediaSubtitle stub ---
    private static MediaSubtitle sub(final String lang, final boolean translatable) {
        return new MediaSubtitle() {
            public String getBaseUrl() { return null; }
            public boolean isTranslatable() { return translatable; }
            public String getLanguageCode() { return lang; }
            public String getVssId() { return null; }
            public String getName() { return lang; }
            public String getMimeType() { return null; }
            public String getCodecs() { return null; }
            public String getType() { return null; }
        };
    }
}
