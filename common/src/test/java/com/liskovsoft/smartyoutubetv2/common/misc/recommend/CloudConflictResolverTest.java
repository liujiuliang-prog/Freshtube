package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class CloudConflictResolverTest {
    private static final long T = 1_700_000_000_000L;

    private static CloudConflictResolver.Intent intent(String s, String t, int mode, double conf) {
        return new CloudConflictResolver.Intent(s, t, mode, conf, null, false);
    }

    @Test
    public void lowConfidenceIsHung() {
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.emptyList(),
                Collections.singletonList(intent("足球", "集锦", CloudConflictResolver.MODE_BLOCK, 0.5)), T);
        assertEquals(0, r.rules.size());
        assertEquals(1, r.pending.size());
        assertEquals("low_confidence", r.conflicts.get(0).type);
    }

    @Test
    public void reversedIsLastWriteWins() {
        CloudConflictResolver.Rule prev = new CloudConflictResolver.Rule(
                "足球", "集锦", CloudConflictResolver.MODE_BLOCK, T - 1000);
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.singletonList(prev),
                Collections.singletonList(intent("足球", "集锦", CloudConflictResolver.MODE_BOOST, 0.9)), T);
        assertEquals(1, r.rules.size());
        assertEquals(CloudConflictResolver.MODE_BOOST, r.rules.get(0).mode);
        assertEquals("reversed", r.conflicts.get(0).type);
    }

    @Test
    public void ambiguousIsHung() {
        CloudConflictResolver.Intent amb = new CloudConflictResolver.Intent(
                "足球", "集锦", CloudConflictResolver.MODE_BOOST, 0.9, "又要又不要", true);
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.emptyList(), Collections.singletonList(amb), T);
        assertEquals(0, r.rules.size());
        assertEquals("ambiguous", r.conflicts.get(0).type);
    }

    @Test
    public void granularitySpecificBoostWins() {
        CloudConflictResolver.Rule broad = new CloudConflictResolver.Rule(
                "足球", "全部", CloudConflictResolver.MODE_BLOCK, T - 1000);
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.singletonList(broad),
                Collections.singletonList(intent("足球", "教学", CloudConflictResolver.MODE_BOOST, 0.95)), T);
        assertEquals(2, r.rules.size());
        assertTrue(hasConflict(r, "granularity"));
    }

    @Test
    public void staleIsSurfacedNotDeleted() {
        CloudConflictResolver.Rule old = new CloudConflictResolver.Rule(
                "足球", "集锦", CloudConflictResolver.MODE_BLOCK, T - 200 * 86400000L);
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.singletonList(old), Collections.emptyList(), T);
        assertEquals(1, r.rules.size());
        assertTrue(hasConflict(r, "stale"));
    }

    @Test
    public void mergeNewestWinsAndTieFavorsBoost() {
        CloudConflictResolver.Rule block = new CloudConflictResolver.Rule("x", "y", CloudConflictResolver.MODE_BLOCK, T);
        CloudConflictResolver.Rule boost = new CloudConflictResolver.Rule("x", "y", CloudConflictResolver.MODE_BOOST, T + 1000);
        List<CloudConflictResolver.Rule> merged = CloudConflictResolver.mergeRules(
                Arrays.asList(Collections.singletonList(block), Collections.singletonList(boost)), T);
        assertEquals(CloudConflictResolver.MODE_BOOST, merged.get(0).mode);

        CloudConflictResolver.Rule boostTie = new CloudConflictResolver.Rule("x", "y", CloudConflictResolver.MODE_BOOST, T);
        List<CloudConflictResolver.Rule> tied = CloudConflictResolver.mergeRules(
                Arrays.asList(Collections.singletonList(block), Collections.singletonList(boostTie)), T);
        assertEquals(CloudConflictResolver.MODE_BOOST, tied.get(0).mode);
    }

    @Test
    public void differentScopesCoexist() {
        CloudConflictResolver.Result r = CloudConflictResolver.resolve(
                Collections.emptyList(),
                Arrays.asList(
                        intent("高尔夫", "集锦", CloudConflictResolver.MODE_BLOCK, 0.9),
                        intent("足球", "教学", CloudConflictResolver.MODE_BOOST, 0.9)), T);
        assertEquals(2, r.rules.size());
    }

    private static boolean hasConflict(CloudConflictResolver.Result r, String type) {
        for (CloudConflictResolver.Conflict c : r.conflicts) {
            if (type.equals(c.type)) return true;
        }
        return false;
    }
}
