package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TopicLabelUtilTest {

    @Test
    public void nullAndEmpty() {
        assertEquals("", TopicLabelUtil.preview(null));
        assertEquals("", TopicLabelUtil.preview(""));
        assertEquals("", TopicLabelUtil.preview("   "));
    }

    @Test
    public void shortTitleIsUnchanged() {
        assertEquals("世界杯足球决赛", TopicLabelUtil.preview("世界杯足球决赛"));
    }

    @Test
    public void trimsWhitespace() {
        assertEquals("世界杯足球决赛", TopicLabelUtil.preview("  世界杯足球决赛  "));
    }

    @Test
    public void stripsLeadingFullWidthBracketTag() {
        assertEquals("韩国音乐合集", TopicLabelUtil.preview("【官方MV】韩国音乐合集"));
    }

    @Test
    public void stripsLeadingAsciiBracketTag() {
        assertEquals("足球精彩集锦", TopicLabelUtil.preview("[4K] 足球精彩集锦"));
    }

    @Test
    public void doesNotStripUnclosedBracket() {
        assertEquals("[未闭合 标题", TopicLabelUtil.preview("[未闭合 标题"));
    }

    @Test
    public void truncatesLongTitleWithEllipsis() {
        String result = TopicLabelUtil.preview("这是一段非常非常长的视频标题用来测试截断是否正常工作并且加上省略号");
        // preview limit is 18 chars + ellipsis
        assertEquals(19, result.length());
        assertEquals("…", result.substring(result.length() - 1));
    }
}
