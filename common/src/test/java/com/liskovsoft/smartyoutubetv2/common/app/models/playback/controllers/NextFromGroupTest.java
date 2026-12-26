package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * Freshtube v34.22: "continue playing the next video in the window you came from".
 * Pure-JVM tests of {@link SuggestionsController#getNextFromGroup(Video)} covering
 * home channel row / subscriptions row / search results row / playlist group,
 * tail stop, skipping non-playable items, and empty/out-of-group safety.
 *
 * <p>{@code getNext()} itself uses {@code Playlist.instance()} (Android Utils static
 * init), so its branch ordering (queue > RD mix > mNextSectionVideo > nextMediaItem
 * > group fallback) is verified by code review; the group-walk kernel it falls back
 * to is fully unit-tested here.</p>
 */
public class NextFromGroupTest {
    @Test
    public void returnsNextPlayableVideoInSameRow() throws Exception {
        Video a = video("a", null);
        Video b = video("b", null);
        Video c = video("c", null);
        VideoGroup group = groupOf(a, b, c);

        assertSame("next after first is second", b, SuggestionsController.getNextFromGroup(a));
        assertSame("next after second is third", c, SuggestionsController.getNextFromGroup(b));
        assertNull("no next after last -> stop at tail", SuggestionsController.getNextFromGroup(c));
        assertSame("verify group wiring", group.get(1), b);
    }

    @Test
    public void skipsUpcomingAndNonPlayableItems() throws Exception {
        Video a = video("a", null);
        Video upcoming = video("upcoming", null);
        upcoming.isUpcoming = true;
        Video noId = new Video(); // hasVideo() == false
        noId.title = "header-ish";
        Video b = video("b", null);

        VideoGroup group = groupOf(a, upcoming, noId, b);
        assertSame(b, SuggestionsController.getNextFromGroup(a));
        assertEquals(4, group.getSize());
    }

    @Test
    public void nullGroupEmptyGroupAndForeignCurrentAreSafe() throws Exception {
        Video orphan = video("orphan", null);
        assertNull(SuggestionsController.getNextFromGroup(null));
        assertNull(SuggestionsController.getNextFromGroup(orphan));

        Video only = video("only", null);
        groupOf(only);
        assertNull(SuggestionsController.getNextFromGroup(only));

        Video a = video("a", null);
        Video b = video("b", null);
        groupOf(a, b);
        Video foreign = video("foreign", null); // not in the group
        assertNull(SuggestionsController.getNextFromGroup(foreign));
    }

    @Test
    public void worksForPlaylistGroupAndSearchRowAlike() throws Exception {
        // Same code path handles playlist-order groups and search/channel rows.
        Video p1 = video("p1", "PL123");
        Video p2 = video("p2", "PL123");
        groupOf(p1, p2);
        assertSame(p2, SuggestionsController.getNextFromGroup(p1));

        Video s1 = video("s1", null);
        Video s2 = video("s2", null);
        s1.searchQuery = "降噪耳机";
        s2.searchQuery = "降噪耳机";
        groupOf(s1, s2);
        assertSame(s2, SuggestionsController.getNextFromGroup(s1));
    }

    @Test
    public void singlePlayableAfterSkippedItems() throws Exception {
        Video a = video("a", null);
        Video upcoming1 = video("u1", null);
        upcoming1.isUpcoming = true;
        Video upcoming2 = video("u2", null);
        upcoming2.isUpcoming = true;
        Video b = video("b", null);
        groupOf(a, upcoming1, upcoming2, b);
        assertSame(b, SuggestionsController.getNextFromGroup(a));
        assertNull(SuggestionsController.getNextFromGroup(b));
    }

    private static Video video(String videoId, String playlistId) {
        Video v = new Video();
        v.videoId = videoId;
        v.playlistId = playlistId;
        return v;
    }

    /** Build a group without add()'s Android-side state-service checks. */
    private static VideoGroup groupOf(Video... items) throws Exception {
        VideoGroup group = new VideoGroup();
        List<Video> list = new ArrayList<>(Arrays.asList(items));
        for (Video v : items) {
            v.setGroup(group);
        }
        Field f = VideoGroup.class.getDeclaredField("mVideos");
        f.setAccessible(true);
        f.set(group, list);
        return group;
    }
}
