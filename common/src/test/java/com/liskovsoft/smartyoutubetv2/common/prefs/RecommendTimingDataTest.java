package com.liskovsoft.smartyoutubetv2.common.prefs;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure unit tests for the timing rules' static helpers. No Android needed.
 */
public class RecommendTimingDataTest {

    @Test
    public void parseRelativeAgeDays_english() {
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("just now"));
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("today"));
        assertEquals(1, RecommendTimingData.parseRelativeAgeDays("yesterday"));
        assertEquals(1, RecommendTimingData.parseRelativeAgeDays("1 day ago"));
        assertEquals(3, RecommendTimingData.parseRelativeAgeDays("3 days ago"));
        assertEquals(14, RecommendTimingData.parseRelativeAgeDays("2 weeks ago"));
        assertEquals(30, RecommendTimingData.parseRelativeAgeDays("1 month ago"));
        assertEquals(365, RecommendTimingData.parseRelativeAgeDays("1 year ago"));
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("Streamed 5 hours ago"));
    }

    @Test
    public void parseRelativeAgeDays_chinese() {
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("今天"));
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("刚刚"));
        assertEquals(1, RecommendTimingData.parseRelativeAgeDays("昨天"));
        assertEquals(3, RecommendTimingData.parseRelativeAgeDays("3天前"));
        assertEquals(7, RecommendTimingData.parseRelativeAgeDays("1周前"));
        assertEquals(30, RecommendTimingData.parseRelativeAgeDays("1个月前"));
        assertEquals(365, RecommendTimingData.parseRelativeAgeDays("1年前"));
        assertEquals(0, RecommendTimingData.parseRelativeAgeDays("5小时前"));
    }

    @Test
    public void parseRelativeAgeDays_japaneseAndUnknown() {
        assertEquals(3, RecommendTimingData.parseRelativeAgeDays("3日前"));
        assertEquals(30, RecommendTimingData.parseRelativeAgeDays("1か月前"));
        // Unknown / empty must be -1 so the caller keeps the video (no false drops).
        assertEquals(-1, RecommendTimingData.parseRelativeAgeDays(""));
        assertEquals(-1, RecommendTimingData.parseRelativeAgeDays(null));
        assertEquals(-1, RecommendTimingData.parseRelativeAgeDays("some promo text"));
    }

    @Test
    public void isNightHour_spanningMidnight() {
        int start = 21, end = 7;
        assertTrue(RecommendTimingData.isNightHour(21, start, end));
        assertTrue(RecommendTimingData.isNightHour(23, start, end));
        assertTrue(RecommendTimingData.isNightHour(0, start, end));
        assertTrue(RecommendTimingData.isNightHour(6, start, end));
        assertFalse(RecommendTimingData.isNightHour(7, start, end));
        assertFalse(RecommendTimingData.isNightHour(12, start, end));
        assertFalse(RecommendTimingData.isNightHour(20, start, end));
    }

    @Test
    public void isNightHour_sameDayWindow() {
        int start = 9, end = 18;
        assertFalse(RecommendTimingData.isNightHour(8, start, end));
        assertTrue(RecommendTimingData.isNightHour(9, start, end));
        assertTrue(RecommendTimingData.isNightHour(17, start, end));
        assertFalse(RecommendTimingData.isNightHour(18, start, end));
        // start == end -> full day
        assertTrue(RecommendTimingData.isNightHour(3, 10, 10));
    }

    @Test
    public void isAlreadyWatched_watchedVsNotWatched() {
        // Not watched: fresh feed item (-1 default) or partially watched
        assertFalse(RecommendTimingData.isAlreadyWatched(-1f));
        assertFalse(RecommendTimingData.isAlreadyWatched(0f));
        assertFalse(RecommendTimingData.isAlreadyWatched(50f));
        assertFalse(RecommendTimingData.isAlreadyWatched(95f)); // >95, not >=

        // Quickly opened and closed (immediately-closed sentinel)
        assertTrue(RecommendTimingData.isAlreadyWatched(10f));

        // Mostly / fully watched
        assertTrue(RecommendTimingData.isAlreadyWatched(96f));
        assertTrue(RecommendTimingData.isAlreadyWatched(100f));
    }

    @Test
    public void detectLanguageFromTitle_scripts() {
        assertEquals("zh", RecommendTimingData.detectLanguageFromTitle("今日新闻播报"));
        assertEquals("zh", RecommendTimingData.detectLanguageFromTitle("美食教程 第3期"));
        assertEquals("ja", RecommendTimingData.detectLanguageFromTitle("日本語の動画です"));
        assertEquals("ja", RecommendTimingData.detectLanguageFromTitle("カタカナと漢字"));
        assertEquals("ja", RecommendTimingData.detectLanguageFromTitle("这才是汉字但有个あ")); // Han + kana -> ja
        assertEquals("ko", RecommendTimingData.detectLanguageFromTitle("한국어 비디오"));
        assertEquals("latin", RecommendTimingData.detectLanguageFromTitle("English tutorial video"));
        assertEquals("latin", RecommendTimingData.detectLanguageFromTitle("Deutschland Berlin"));
        assertEquals(null, RecommendTimingData.detectLanguageFromTitle("12345 67890"));
        assertEquals(null, RecommendTimingData.detectLanguageFromTitle("!!! ???"));
        assertEquals(null, RecommendTimingData.detectLanguageFromTitle(""));
        assertEquals(null, RecommendTimingData.detectLanguageFromTitle(null));
    }

    @Test
    public void normalizeLang_localeVariants() {
        assertEquals("zh", RecommendTimingData.normalizeLang("zh"));
        assertEquals("zh", RecommendTimingData.normalizeLang("zh_CN"));
        assertEquals("zh", RecommendTimingData.normalizeLang("zh-Hans"));
        assertEquals("en", RecommendTimingData.normalizeLang("EN_us"));
        assertEquals("ja", RecommendTimingData.normalizeLang("ja"));
        assertEquals(null, RecommendTimingData.normalizeLang(""));
        assertEquals(null, RecommendTimingData.normalizeLang(null));
        assertEquals(null, RecommendTimingData.normalizeLang("und"));
    }

    @Test
    public void isLanguageAllowed_conservativeMatching() {
        // Chinese user: Chinese kept, others dropped
        assertTrue(RecommendTimingData.isLanguageAllowed("今日新闻", "zh"));
        assertTrue(RecommendTimingData.isLanguageAllowed("English news today", "zh")); // latin always kept
        assertFalse(RecommendTimingData.isLanguageAllowed("한국어 뉴스", "zh"));
        assertFalse(RecommendTimingData.isLanguageAllowed("日本語のニュース", "zh"));

        // Japanese user: kana and Han-only both kept (Japanese uses Han)
        assertTrue(RecommendTimingData.isLanguageAllowed("日本語ニュース", "ja"));
        assertTrue(RecommendTimingData.isLanguageAllowed("漢字だけのタイトル", "ja"));
        assertFalse(RecommendTimingData.isLanguageAllowed("한국어", "ja"));

        // Latin titles always kept for any user (can't distinguish en/de/fr)
        assertTrue(RecommendTimingData.isLanguageAllowed("Hello world", "de"));
        assertTrue(RecommendTimingData.isLanguageAllowed("Bonjour le monde", "en"));

        // Unknown title language or user language -> keep (no false drops)
        assertTrue(RecommendTimingData.isLanguageAllowed("12345", "zh"));
        assertTrue(RecommendTimingData.isLanguageAllowed("今日新闻", null));
        assertTrue(RecommendTimingData.isLanguageAllowed("今日新闻", ""));
    }

    @Test
    public void containsSleepKeyword_caseInsensitiveAndCjk() {
        List<String> kws = Arrays.asList("助眠", "入睡", "sleep", "white noise", "asmr");
        assertTrue(RecommendTimingData.containsSleepKeyword("快速入睡 guides", kws));
        assertTrue(RecommendTimingData.containsSleepKeyword("助眠 白噪音 3小时", kws));
        assertTrue(RecommendTimingData.containsSleepKeyword("BEST SLEEP MUSIC", kws));
        assertTrue(RecommendTimingData.containsSleepKeyword("relaxing white noise", kws));
        assertTrue(RecommendTimingData.containsSleepKeyword("ASMR bedtime", kws));
        assertFalse(RecommendTimingData.containsSleepKeyword("今日新闻播报", kws));
        assertFalse(RecommendTimingData.containsSleepKeyword(null, kws));
        assertFalse(RecommendTimingData.containsSleepKeyword("sleep", Collections.emptyList()));
    }
}
