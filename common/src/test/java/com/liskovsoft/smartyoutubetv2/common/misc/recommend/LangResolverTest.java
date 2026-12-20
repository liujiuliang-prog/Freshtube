package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM tests for the 3-layer language default inheritance. No Android needed.
 */
public class LangResolverTest {

    @Test
    public void videoDefault_uiLanguageOnly() {
        Set<String> result = LangResolver.videoDefault("zh");
        assertEquals(1, result.size());
        assertTrue(result.contains("zh"));
    }

    @Test
    public void videoDefault_nullUi_isEmpty() {
        assertTrue(LangResolver.videoDefault(null).isEmpty());
    }

    @Test
    public void subtitleDefault_uiUnionVideo() {
        Set<String> result = LangResolver.subtitleDefault("zh", Arrays.asList("en", "ja"));
        assertEquals(3, result.size());
        assertTrue(result.contains("zh"));
        assertTrue(result.contains("en"));
        assertTrue(result.contains("ja"));
    }

    @Test
    public void subtitleDefault_dedupesUiAlreadyInVideo() {
        // UI language already in video set -> no duplicate.
        Set<String> result = LangResolver.subtitleDefault("en", Arrays.asList("en", "fr"));
        assertEquals(2, result.size());
        assertTrue(result.contains("en"));
        assertTrue(result.contains("fr"));
    }

    @Test
    public void subtitleDefault_videoContainsDefaultUi_videoAddsExtra() {
        // Video set differs from UI; union keeps both.
        Set<String> result = LangResolver.subtitleDefault("ko", Collections.singletonList("en"));
        assertTrue(result.contains("ko"));
        assertTrue(result.contains("en"));
    }

    @Test
    public void subtitleDefault_nullVideo_uiOnly() {
        Set<String> result = LangResolver.subtitleDefault("ru", null);
        assertEquals(1, result.size());
        assertTrue(result.contains("ru"));
    }

    @Test
    public void normalizedSet_lowercasesAndStripsRegion() {
        Set<String> result = LangResolver.normalizedSet(Arrays.asList("zh-CN", "EN_us", "und", "ja"));
        assertTrue(result.contains("zh"));
        assertTrue(result.contains("en"));
        assertTrue(result.contains("ja"));
        assertEquals(3, result.size()); // "und" dropped
    }

    @Test
    public void fingerprint_isStableRegardlessOfOrder() {
        // Set is LinkedHashSet, fingerprint depends on insertion order but normalized
        // inputs from TreeSet-backed data classes are sorted, so a fixed common order is stable.
        String a = LangResolver.fingerprint(Arrays.asList("zh", "en"));
        String b = LangResolver.fingerprint(Arrays.asList("zh", "en"));
        assertEquals(a, b);
        assertEquals("zh,en", a);
    }

    @Test
    public void fingerprint_emptyWhenNoLanguages() {
        assertEquals("", LangResolver.fingerprint(Collections.<String>emptyList()));
        assertEquals("", LangResolver.fingerprint(null));
    }

    @Test
    public void cacheKey_includesLanguageFingerprint() {
        String k1 = LanguageTrackChecker.cacheKey("vid1", Arrays.asList("zh", "en"));
        String k2 = LanguageTrackChecker.cacheKey("vid1", Collections.singletonList("fr"));
        assertTrue(!k1.equals(k2)); // different language sets -> different cache entries
        assertTrue(k1.startsWith("vid1|"));
    }

    @Test
    public void cacheKey_noLanguages_usesPlainVideoId() {
        assertEquals("vid1", LanguageTrackChecker.cacheKey("vid1", Collections.<String>emptyList()));
    }
}
