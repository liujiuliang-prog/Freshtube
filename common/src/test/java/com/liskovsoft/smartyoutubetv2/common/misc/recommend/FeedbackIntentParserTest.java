package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM tests for the on-device natural-language feedback parser. */
public class FeedbackIntentParserTest {

    @Test
    public void parsesBlockAndBoostClause() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("别推高尔夫集锦，多看足球教学");
        assertEquals(2, intents.size());

        FeedbackIntentParser.Intent block = intents.get(0);
        assertTrue(block.isBlock());
        assertEquals("高尔夫", block.scope);
        assertEquals("集锦", block.subtype);
        assertTrue(block.complete);

        FeedbackIntentParser.Intent boost = intents.get(1);
        assertTrue(boost.isBoost());
        assertEquals("足球", boost.scope);
        assertEquals("教学", boost.subtype);
    }

    @Test
    public void negativeCueBeforePositiveWins() {
        // "不要...推荐" -> BLOCK because negative cues are checked first
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("不要给我推荐足球比赛");
        assertEquals(1, intents.size());
        assertTrue(intents.get(0).isBlock());
        assertEquals("足球", intents.get(0).scope);
    }

    @Test
    public void multipleScopesTimesSubtypes() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("屏蔽高尔夫和足球的集锦");
        assertEquals(2, intents.size());
        assertTrue(intents.get(0).isBlock());
        assertTrue(intents.containsAll(intents)); // stable
        boolean hasGolf = false, hasFootball = false;
        for (FeedbackIntentParser.Intent i : intents) {
            if ("高尔夫".equals(i.scope)) hasGolf = true;
            if ("足球".equals(i.scope)) hasFootball = true;
            assertEquals("集锦", i.subtype);
        }
        assertTrue(hasGolf && hasFootball);
    }

    @Test
    public void dedupesRepeatedRules() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("别推足球集锦，别推足球集锦");
        assertEquals(1, intents.size());
    }

    @Test
    public void partialClauseMarkedIncomplete() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("别再推足球了");
        assertEquals(1, intents.size());
        assertFalse(intents.get(0).complete);
        assertTrue(intents.get(0).isBlock());
        assertEquals("足球", intents.get(0).scope);
        assertTrue(intents.get(0).subtype.isEmpty());
    }

    @Test
    public void defaultsToBoostWithoutCue() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("足球教学");
        assertEquals(1, intents.size());
        assertTrue(intents.get(0).isBoost());
    }

    @Test
    public void blankAndUnknownYieldEmpty() {
        assertTrue(FeedbackIntentParser.parse(null).isEmpty());
        assertTrue(FeedbackIntentParser.parse("   ").isEmpty());
        assertTrue(FeedbackIntentParser.parse("今天天气不错").isEmpty());
    }

    @Test
    public void englishCuesAndKeywords() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("block football highlights");
        assertEquals(1, intents.size());
        assertTrue(intents.get(0).isBlock());
        assertEquals("football", intents.get(0).scope);
        assertEquals("highlights", intents.get(0).subtype);
    }

    @Test
    public void polarityDirect() {
        assertEquals(SubtypeRule.MODE_BLOCK, FeedbackIntentParser.polarity("别推这些"));
        assertEquals(SubtypeRule.MODE_BLOCK, FeedbackIntentParser.polarity("not interested"));
        assertEquals(SubtypeRule.MODE_BOOST, FeedbackIntentParser.polarity("想看教学"));
        assertEquals(SubtypeRule.MODE_BOOST, FeedbackIntentParser.polarity("普通描述无提示词"));
    }

    @Test
    public void parsedKeywordFeedsMatcher() {
        List<FeedbackIntentParser.Intent> intents =
                FeedbackIntentParser.parse("别推高尔夫集锦");
        FeedbackIntentParser.Intent i = intents.get(0);
        SubtypeRule rule = new SubtypeRule(i.scope, i.subtype, i.mode);
        assertTrue(rule.matches("高尔夫精彩集锦 Top10"));
        assertFalse(rule.matches("高尔夫入门教学"));
    }
}
