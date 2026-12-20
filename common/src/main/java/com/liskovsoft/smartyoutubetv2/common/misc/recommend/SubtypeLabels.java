package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A small built-in vocabulary of "big category" (scope) and sub-type labels,
 * each with Chinese + English matching keywords. Used to (a) prefill the fine
 * preference dialog with suggestions inferred from a video title and (b) let
 * the user pick a preset label instead of hand-typing on a TV remote.
 *
 * <p>Android-free / deterministic for JVM unit tests. Display names are
 * localized in resources by the Presenter via the stable {@code id}; the
 * keyword lists here are intentionally bilingual because video titles on
 * YouTube may be in Chinese or English.</p>
 */
public final class SubtypeLabels {

    /** A preset label: stable id + bilingual matching keywords + English fallback name. */
    public static class Label {
        public final String id;
        public final String defaultName;
        public final String[] keywords;

        public Label(String id, String defaultName, String... keywords) {
            this.id = id;
            this.defaultName = defaultName;
            this.keywords = keywords;
        }

        /** Case-insensitive, locale-independent keyword hit against the text. */
        public boolean matches(String text) {
            if (text == null || text.isEmpty()) {
                return false;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            for (String kw : keywords) {
                if (kw != null && !kw.isEmpty() && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            return false;
        }
    }

    // Big categories (the "scope" of the rule).
    public static final Label[] SCOPES = {
            new Label("football", "Football", "football", "soccer", "足球"),
            new Label("golf", "Golf", "golf", "高尔夫"),
            new Label("basketball", "Basketball", "basketball", "nba", "篮球"),
            new Label("tennis", "Tennis", "tennis", "网球"),
            new Label("baseball", "Baseball", "baseball", "棒球"),
            new Label("music", "Music", "music", "mv", "音乐", "歌曲"),
            new Label("movie", "Movie", "movie", "film", "电影", "影视"),
            new Label("game", "Gaming", "gaming", "gameplay", "游戏")
    };

    // Sub-types (the "subtype" of the rule). Generic across scopes.
    public static final Label[] SUBTYPES = {
            new Label("tutorial", "Tutorial", "tutorial", "how to", "lesson", "教学", "教程", "入门", "技巧"),
            new Label("match", "Match", "match", "比赛", "赛事", "live", "直播", " vs "),
            new Label("highlights", "Highlights", "highlights", "集锦", "精彩", "精华", "best moments", "top 10", "十佳"),
            new Label("league", "League", "league", "联赛", "premier", "英超", "西甲", "中超", "regular season"),
            new Label("worldcup", "World Cup", "world cup", "worldcup", "世界杯", "fifa", "championship", "世锦赛", "锦标赛"),
            new Label("course", "Course", "course", "球场", "场地", "球场攻略"),
            new Label("training", "Training", "training", "训练", "健身", "workout", "练习"),
            new Label("commentary", "Commentary", "commentary", "解说", "评论", "分析", "review"),
            new Label("fullmatch", "Full match", "full match", "fulltime", "全场", "完整比赛", "replay", "回放")
    };

    private SubtypeLabels() {
    }

    /** Return ids of scope labels whose keywords appear in the title. */
    public static List<String> detectScopes(String title) {
        return detect(title, SCOPES);
    }

    /** Return ids of subtype labels whose keywords appear in the title. */
    public static List<String> detectSubtypes(String title) {
        return detect(title, SUBTYPES);
    }

    private static List<String> detect(String title, Label[] labels) {
        List<String> result = new ArrayList<>();
        if (title == null || title.isEmpty()) {
            return result;
        }
        for (Label label : labels) {
            if (label.matches(title)) {
                result.add(label.id);
            }
        }
        return result;
    }

    /** Find a label by id in the given array, or null. */
    public static Label find(Label[] labels, String id) {
        if (labels == null || id == null) {
            return null;
        }
        for (Label label : labels) {
            if (id.equals(label.id)) {
                return label;
            }
        }
        return null;
    }

    public static Label findScope(String id) {
        return find(SCOPES, id);
    }

    public static Label findSubtype(String id) {
        return find(SUBTYPES, id);
    }

    /**
     * The keyword to persist for a label: if the title actually contains one of
     * the label's keywords, use that concrete keyword (better match for the
     * exact video); otherwise fall back to the label's id (English) so the rule
     * still works across languages.
     */
    public static String keywordFor(Label label, String title) {
        if (label == null) {
            return null;
        }
        if (title != null && !title.isEmpty()) {
            String lower = title.toLowerCase(Locale.ROOT);
            for (String kw : label.keywords) {
                if (kw != null && !kw.isEmpty() && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                    return kw;
                }
            }
        }
        return label.id;
    }
}
