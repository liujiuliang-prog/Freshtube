package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.smartyoutubetv2.common.prefs.SubtypePreferenceData;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for the "big category × sub-type" preference matcher.
 * Covers the user's scenarios: football highlights vs league/World Cup,
 * golf tutorial vs match/course — an AND match so a coarse keyword never
 * over-blocks the whole category.
 */
public class SubtypePreferenceTest {

    private static SubtypeRule block(String scope, String sub) {
        return new SubtypeRule(scope, sub, SubtypeRule.MODE_BLOCK);
    }

    private static SubtypeRule boost(String scope, String sub) {
        return new SubtypeRule(scope, sub, SubtypeRule.MODE_BOOST);
    }

    // ---- AND matching ----

    @Test
    public void bothWordsRequired() {
        SubtypeRule r = block("足球", "集锦");
        assertTrue(r.matches("足球精彩集锦 Top10"));
        assertTrue(r.matches("足球联赛集锦")); // both words present
        assertFalse(r.matches("英超联赛集锦")); // has 集锦 but no 足球 scope
        assertFalse(r.matches("足球联赛全场"));
        assertFalse(r.matches("高尔夫集锦"));
        assertFalse(r.matches("足球"));
        assertFalse(r.matches("集锦"));
    }

    @Test
    public void scopeFromAuthorSubtypeFromTitle() {
        // scope in author, subtype in title, combined text still matches
        SubtypeRule r = block("足球频道", "集锦");
        assertTrue(r.matches("本周集锦", "足球频道官方"));
    }

    @Test
    public void caseInsensitiveAndBlankSafe() {
        assertTrue(SubtypeRule.matches("Football Highlights 2026", "football", "highlights"));
        assertFalse(SubtypeRule.matches(null, "football", "highlights"));
        assertFalse(SubtypeRule.matches("Football Highlights", "", "highlights"));
        assertFalse(SubtypeRule.matches("Football Highlights", "football", "  "));
    }

    // ---- BLOCK / BOOST queries ----

    @Test
    public void blockOnlyMatchingSlice() {
        List<SubtypeRule> rules = Arrays.asList(block("足球", "集锦"));
        // highlights -> blocked
        assertTrue(SubtypePreferenceData.isBlocked(rules, "足球集锦", ""));
        // league / world cup -> kept
        assertFalse(SubtypePreferenceData.isBlocked(rules, "足球联赛", ""));
        assertFalse(SubtypePreferenceData.isBlocked(rules, "世界杯决赛", ""));
        // boost query unaffected
        assertFalse(SubtypePreferenceData.isBoosted(rules, "足球集锦", ""));
    }

    @Test
    public void boostIsSoftNeverHides() {
        List<SubtypeRule> rules = Arrays.asList(boost("高尔夫", "教学"));
        assertTrue(SubtypePreferenceData.isBoosted(rules, "高尔夫入门教学", ""));
        assertFalse(SubtypePreferenceData.isBoosted(rules, "高尔夫比赛", ""));
        assertFalse(SubtypePreferenceData.isBlocked(rules, "高尔夫入门教学", ""));
    }

    @Test
    public void mixedBlockAndBoostRules() {
        List<SubtypeRule> rules = Arrays.asList(
                block("足球", "集锦"), boost("足球", "联赛"), boost("高尔夫", "教学"));
        assertTrue(SubtypePreferenceData.isBlocked(rules, "足球集锦", ""));
        assertTrue(SubtypePreferenceData.isBoosted(rules, "足球联赛", ""));
        assertTrue(SubtypePreferenceData.isBoosted(rules, "高尔夫教学", ""));
        // a video of the same category but different subtype: no action
        assertFalse(SubtypePreferenceData.isBlocked(rules, "足球世界杯", ""));
        assertFalse(SubtypePreferenceData.isBoosted(rules, "足球世界杯", ""));
    }

    @Test
    public void emptyRulesNeverMatch() {
        assertFalse(SubtypePreferenceData.isBlocked(new ArrayList<>(), "足球集锦", ""));
        assertFalse(SubtypePreferenceData.isBoosted(null, "足球集锦", ""));
    }

    // ---- key / dedupe ----

    @Test
    public void keyIsScopeSubtypeMode() {
        assertEquals(SubtypeRule.key("足球", "集锦", SubtypeRule.MODE_BLOCK),
                block("足球", "集锦").key());
        assertEquals(new SubtypeRule(" 足球 ", " 集锦 ", SubtypeRule.MODE_BLOCK),
                block("足球", "集锦"));
        assertFalse(block("足球", "集锦")
                .equals(boost("足球", "集锦")));
    }

    // ---- preset label detection ----

    @Test
    public void detectScopeAndSubtype() {
        assertTrue(SubtypeLabels.detectScopes("足球世界杯决赛").contains("football"));
        assertTrue(SubtypeLabels.detectScopes("高尔夫球场攻略").contains("golf"));
        assertTrue(SubtypeLabels.detectSubtypes("足球精彩集锦").contains("highlights"));
        assertTrue(SubtypeLabels.detectSubtypes("高尔夫入门教学").contains("tutorial"));
        assertTrue(SubtypeLabels.detectSubtypes("英超联赛").contains("league"));
    }

    @Test
    public void keywordForUsesConcreteHit() {
        SubtypeLabels.Label football = SubtypeLabels.findScope("football");
        assertEquals("足球", SubtypeLabels.keywordFor(football, "足球世界杯"));
        assertEquals("football", SubtypeLabels.keywordFor(football, "FIFA World Cup"));
        // fallback to stable id when no keyword hits
        assertEquals("football", SubtypeLabels.keywordFor(football, "some random title"));
    }

    @Test
    public void boostFactorAppliedInScore() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = new RankedVideo("id1");
        v.title = "足球联赛";
        v.source = RankedVideo.SOURCE_RECOMMENDED;
        v.publishedAt = System.currentTimeMillis();
        v.isEvergreen = true;
        FeedRankingEngine.score(v, System.currentTimeMillis(), cfg);
        double base = v.score;
        v.boostFactor = 1.0 + cfg.boost;
        FeedRankingEngine.score(v, System.currentTimeMillis(), cfg);
        assertEquals(base * (1.0 + cfg.boost), v.score, 1e-9);
        assertTrue(v.reasons.contains("subtype:boost"));
    }
}
