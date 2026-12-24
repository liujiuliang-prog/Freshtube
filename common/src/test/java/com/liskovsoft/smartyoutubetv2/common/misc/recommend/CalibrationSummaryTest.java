package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Pure-JVM tests for the search calibration transparency summary. */
public class CalibrationSummaryTest {

    @Test
    public void noUserOptions_noActiveConstraints() {
        assertTrue(CalibrationSummary.activeConstraints(0).isEmpty());
    }

    @Test
    public void dateWindow_detectedOnce() {
        List<CalibrationSummary.Constraint> c = CalibrationSummary.activeConstraints(
                SearchOptions.UPLOAD_DATE_THIS_WEEK);
        assertEquals(1, c.size());
        assertEquals(CalibrationSummary.Constraint.TIME_WINDOW, c.get(0));
    }

    @Test
    public void allHardConstraints_detectedInStableOrder() {
        int opts = SearchOptions.UPLOAD_DATE_TODAY
                | SearchOptions.DURATION_OVER_20
                | SearchOptions.FEATURE_4K
                | SearchOptions.FEATURE_HDR
                | SearchOptions.FEATURE_LIVE;
        List<CalibrationSummary.Constraint> c = CalibrationSummary.activeConstraints(opts);
        assertEquals(Arrays.asList(
                CalibrationSummary.Constraint.TIME_WINDOW,
                CalibrationSummary.Constraint.DURATION,
                CalibrationSummary.Constraint.FEATURE_4K,
                CalibrationSummary.Constraint.LIVE,
                CalibrationSummary.Constraint.HDR), c);
    }

    @Test
    public void sortBits_areNotHardConstraints() {
        int opts = SearchOptions.SORT_BY_VIEW_COUNT | SearchOptions.TYPE_VIDEO;
        assertTrue(CalibrationSummary.activeConstraints(opts).isEmpty());
    }

    @Test
    public void droppedCount_neverNegative() {
        assertEquals(17, CalibrationSummary.droppedCount(35, 18));
        assertEquals(0, CalibrationSummary.droppedCount(10, 10));
        assertEquals(0, CalibrationSummary.droppedCount(3, 9));
    }

    @Test
    public void oneLine_includesCountsStrengthProfileAndConstraints() {
        String line = CalibrationSummary.oneLine("4 queries", 35, 18, "Standard", "Balanced",
                162L, Arrays.asList("this week", "4K"), " · ");
        assertTrue(line.contains("4 queries · 162ms"));
        assertTrue(line.contains("35 -> 18"));
        assertTrue(line.contains("Standard"));
        assertTrue(line.contains("Balanced"));
        assertTrue(line.contains("this week, 4K"));
    }

    @Test
    public void oneLine_noConstraints_omitsConstraintTail() {
        String line = CalibrationSummary.oneLine("1 query", 20, 20, "Rank only", "Popular",
                88L, new ArrayList<String>(), " | ");
        assertEquals("1 query | 88ms | 20 -> 20 | Rank only | Popular", line);
    }

    @Test
    public void emptyLine_isHonestAboutNoExactMatch() {
        String line = CalibrationSummary.emptyLine("no exact match", 35,
                Arrays.asList("4K"), " · ");
        assertTrue(line.contains("no exact match"));
        assertTrue(line.contains("35 -> 0"));
        assertTrue(line.contains("4K"));
    }

    @Test
    public void briefLine_isPlainLanguageWithoutEngineInternals() {
        String line = CalibrationSummary.briefLine(18, "%d results",
                Arrays.asList("this week", "4K"), " · ");
        assertEquals("18 results · this week, 4K", line);
    }

    @Test
    public void briefLine_noConstraints_showsCountOnly() {
        String line = CalibrationSummary.briefLine(20, "%d results",
                new ArrayList<String>(), " · ");
        assertEquals("20 results", line);
    }

    @Test
    public void briefEmptyLine_isHonestWithoutRawCounts() {
        String line = CalibrationSummary.briefEmptyLine("no exact match (not relaxed)",
                Arrays.asList("4K"), " · ");
        assertEquals("no exact match (not relaxed) · 4K", line);
    }
}
