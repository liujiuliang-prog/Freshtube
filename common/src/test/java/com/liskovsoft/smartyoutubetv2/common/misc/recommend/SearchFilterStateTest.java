package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pure-JVM tests for the v34.13 flat 6-dimension visual filter panel model. */
public class SearchFilterStateTest {

    @Test
    public void subscriberTierMapsToExactThreshold() {
        assertEquals(0L, SearchFilterState.minSubscriberCount(SearchFilterState.SUB_ANY));
        assertEquals(10_000L, SearchFilterState.minSubscriberCount(SearchFilterState.SUB_10K));
        assertEquals(100_000L, SearchFilterState.minSubscriberCount(SearchFilterState.SUB_100K));
    }

    @Test
    public void typeDerivesVideoForm() {
        assertEquals(0, SearchFilterState.videoForm(SearchFilterState.TYPE_ANY));
        assertEquals(0, SearchFilterState.videoForm(SearchFilterState.TYPE_CHANNEL));
        assertEquals(1, SearchFilterState.videoForm(SearchFilterState.TYPE_LONG_VIDEO));
        assertEquals(2, SearchFilterState.videoForm(SearchFilterState.TYPE_SHORT_VIDEO));
    }

    @Test
    public void longAndShortUseTypeVideoAsRecallPool() {
        int longOpts = SearchFilterState.toNativeOptions(0, 0,
                SearchFilterState.TYPE_LONG_VIDEO, 0, 0);
        int shortOpts = SearchFilterState.toNativeOptions(0, 0,
                SearchFilterState.TYPE_SHORT_VIDEO, 0, 0);
        assertEquals(SearchOptions.TYPE_VIDEO, longOpts);
        assertEquals(SearchOptions.TYPE_VIDEO, shortOpts);
    }

    @Test
    public void toNativeOptions_combinesAllNativeDimensions() {
        int opts = SearchFilterState.toNativeOptions(
                SearchFilterState.DATE_WEEK,
                SearchFilterState.DUR_OVER_20,
                SearchFilterState.TYPE_CHANNEL,
                SearchFilterState.FEAT_LIVE,
                SearchFilterState.SORT_VIEWS);
        assertEquals(SearchOptions.UPLOAD_DATE_THIS_WEEK
                | SearchOptions.DURATION_OVER_20
                | SearchOptions.TYPE_CHANNEL
                | SearchOptions.FEATURE_LIVE
                | SearchOptions.SORT_BY_VIEW_COUNT, opts);
    }

    @Test
    public void toNativeOptions_4kAndHdrAreNotHardFilters() {
        assertEquals(0, SearchFilterState.toNativeOptions(0, 0, 0, SearchFilterState.FEAT_4K, 0));
        assertEquals(0, SearchFilterState.toNativeOptions(0, 0, 0, SearchFilterState.FEAT_HDR, 0));
    }

    @Test
    public void qualityPreference_only4kAndHdr() {
        assertEquals(0, SearchFilterState.qualityPreference(SearchFilterState.FEAT_ANY));
        assertEquals(0, SearchFilterState.qualityPreference(SearchFilterState.FEAT_LIVE));
        assertEquals(SearchFilterState.FEAT_4K, SearchFilterState.qualityPreference(SearchFilterState.FEAT_4K));
        assertEquals(SearchFilterState.FEAT_HDR, SearchFilterState.qualityPreference(SearchFilterState.FEAT_HDR));
    }

    @Test
    public void activeDimensions_ordersAndOmitsDefaults() {
        List<Integer> dims = SearchFilterState.activeDimensions(
                SearchFilterState.SUB_10K, SearchFilterState.DATE_WEEK, 0,
                SearchFilterState.TYPE_SHORT_VIDEO, 0, SearchFilterState.SORT_VIEWS);
        assertEquals(Arrays.asList(
                SearchFilterState.DIM_SUBSCRIBERS,
                SearchFilterState.DIM_DATE,
                SearchFilterState.DIM_TYPE,
                SearchFilterState.DIM_SORT), dims);
    }

    @Test
    public void activeDimensions_allAny_returnsEmpty() {
        assertTrue(SearchFilterState.activeDimensions(0, 0, 0, 0, 0, 0).isEmpty());
    }

    @Test
    public void parseSubscriberCount_handlesEnglishKMB() {
        assertEquals(1_200L, SearchFilterState.parseSubscriberCount("1.2K subscribers"));
        assertEquals(2_500_000L, SearchFilterState.parseSubscriberCount("2.5M subscribers"));
        assertEquals(1_000_000_000L, SearchFilterState.parseSubscriberCount("1B subscribers"));
        assertEquals(786_000L, SearchFilterState.parseSubscriberCount("786K subscribers"));
    }

    @Test
    public void parseSubscriberCount_handlesChineseWanYi() {
        assertEquals(12_000L, SearchFilterState.parseSubscriberCount("1.2万位订阅者"));
        assertEquals(120_000_000L, SearchFilterState.parseSubscriberCount("1.2亿订阅"));
        assertEquals(5_000L, SearchFilterState.parseSubscriberCount("5000 位订阅者"));
    }

    @Test
    public void parseSubscriberCount_handlesHiddenAndGarbage() {
        assertEquals(-1L, SearchFilterState.parseSubscriberCount("订阅人数已隐藏"));
        assertEquals(-1L, SearchFilterState.parseSubscriberCount("Subscriber count hidden"));
        assertEquals(-1L, SearchFilterState.parseSubscriberCount(null));
        assertEquals(-1L, SearchFilterState.parseSubscriberCount(""));
        assertEquals(-1L, SearchFilterState.parseSubscriberCount("no digits"));
    }

    @Test
    public void calibrationSummaryFromPanel_includesNewConstraints() {
        List<CalibrationSummary.Constraint> c = CalibrationSummary.activeConstraintsFromPanel(
                SearchFilterState.SUB_100K,
                SearchFilterState.DATE_WEEK,
                SearchFilterState.DUR_4_20,
                SearchFilterState.TYPE_LONG_VIDEO,
                SearchFilterState.FEAT_LIVE);
        assertEquals(Arrays.asList(
                CalibrationSummary.Constraint.SUBSCRIBERS,
                CalibrationSummary.Constraint.TIME_WINDOW,
                CalibrationSummary.Constraint.DURATION,
                CalibrationSummary.Constraint.LONG_VIDEO,
                CalibrationSummary.Constraint.LIVE), c);
    }

    @Test
    public void calibrationSummaryFromPanel_4kHdrAreNotHardConstraints() {
        assertTrue(CalibrationSummary.activeConstraintsFromPanel(
                0, 0, 0, 0, SearchFilterState.FEAT_4K).isEmpty());
        assertTrue(CalibrationSummary.activeConstraintsFromPanel(
                0, 0, 0, 0, SearchFilterState.FEAT_HDR).isEmpty());
    }

    @Test
    public void calibrationSummaryFromPanel_shortVideoDetected() {
        List<CalibrationSummary.Constraint> c = CalibrationSummary.activeConstraintsFromPanel(
                0, 0, 0, SearchFilterState.TYPE_SHORT_VIDEO, 0);
        assertEquals(Arrays.asList(CalibrationSummary.Constraint.SHORT_VIDEO), c);
    }
}
