package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SubtitleTranslatorTest {

    private static SubtitleTranslator.Config cfg() {
        return new SubtitleTranslator.Config("https://api.openai.com/v1", "sk-test", "gpt-4o-mini", "简体中文");
    }

    @Test
    public void config_urlAndUsable() {
        SubtitleTranslator.Config c = cfg();
        assertTrue(c.isUsable());
        assertEquals("https://api.openai.com/v1/chat/completions", c.chatCompletionsUrl());
        assertEquals("https://my.gw/v1/chat/completions",
                new SubtitleTranslator.Config("https://my.gw/v1/", "k", "", "").chatCompletionsUrl());
        assertEquals("https://my.gw/v1/chat/completions",
                new SubtitleTranslator.Config("https://my.gw/v1/chat/completions", "k", "", "").chatCompletionsUrl());
        assertEquals(SubtitleTranslator.DEFAULT_MODEL,
                new SubtitleTranslator.Config("https://x", "k", "", "").model);
        assertFalse(new SubtitleTranslator.Config("https://x", "", "", "").isUsable());
    }

    @Test
    public void buildRequestJson_containsNumberedLinesAndEscapes() {
        String json = SubtitleTranslator.buildRequestJson(cfg(),
                Arrays.asList("Hello \"world\"", "第二行"));
        assertNotNull(json);
        assertTrue(json.contains("\"model\":\"gpt-4o-mini\""));
        assertTrue(json.contains("1|Hello \\\"world\\\""));
        assertTrue(json.contains("2|第二行"));
        assertTrue(json.contains("简体中文"));
    }

    @Test
    public void parseResponseJson_alignedOneToOne() {
        String resp = "{\"choices\":[{\"message\":{\"role\":\"assistant\","
                + "\"content\":\"1|你好\\n2|世界\\n\"}}]}";
        List<String> out = SubtitleTranslator.parseResponseJson(resp, 2);
        assertNotNull(out);
        assertEquals(Arrays.asList("你好", "世界"), out);
    }

    @Test
    public void parseResponseJson_outOfOrderNumbersStillAlign() {
        String resp = "{\"choices\":[{\"message\":{\"content\":\"2|世界\\n1|你好\"}}]}";
        assertEquals(Arrays.asList("你好", "世界"), SubtitleTranslator.parseResponseJson(resp, 2));
    }

    @Test
    public void parseResponseJson_incompleteOrBlank_fallsBackToNull() {
        String missing = "{\"choices\":[{\"message\":{\"content\":\"1|你好\"}}]}";
        assertNull(SubtitleTranslator.parseResponseJson(missing, 2));
        String blank = "{\"choices\":[{\"message\":{\"content\":\"1|你好\\n2|\"}}]}";
        assertNull(SubtitleTranslator.parseResponseJson(blank, 2));
        // Extra out-of-range numbered lines are tolerated as long as 1..N are all present.
        String extra = "{\"choices\":[{\"message\":{\"content\":\"1|你好\\n2|世界\\n3|多出\"}}]}";
        assertEquals(Arrays.asList("你好", "世界"), SubtitleTranslator.parseResponseJson(extra, 2));
        assertNull(SubtitleTranslator.parseResponseJson("{}", 2));
        assertNull(SubtitleTranslator.parseResponseJson(null, 2));
    }

    @Test
    public void parseNumberedLines_proseWithNumbersIgnored() {
        String content = "Sure! Here is the translation:\n1|你好\n2|世界\nDone.";
        assertEquals(Arrays.asList("你好", "世界"), SubtitleTranslator.parseNumberedLines(content, 2));
    }

    @Test
    public void chunk_respectsLineAndCharBudgets() {
        List<List<String>> chunks = SubtitleTranslator.chunk(
                Arrays.asList("aaaa", "bbbb", "cccc", "dddd", "eeee"), 2, 100);
        assertEquals(3, chunks.size());
        assertEquals(Arrays.asList("aaaa", "bbbb"), chunks.get(0));
        assertEquals(Arrays.asList("cccc", "dddd"), chunks.get(1));
        assertEquals(Collections.singletonList("eeee"), chunks.get(2));

        List<List<String>> byChars = SubtitleTranslator.chunk(
                Arrays.asList("12345", "12345", "12345"), 20, 11);
        assertEquals(2, byChars.size());
        assertEquals(2, byChars.get(0).size());
    }

    @Test
    public void cache_boundedAndClearable() {
        SubtitleTranslator.Cache cache = new SubtitleTranslator.Cache();
        cache.put("a", "甲");
        assertEquals("甲", cache.get("a"));
        assertNull(cache.get("b"));
        for (int i = 0; i < 3000; i++) {
            cache.put("k" + i, "v" + i);
        }
        assertTrue(cache.size() <= 2000);
        cache.clear();
        assertEquals(0, cache.size());
    }

    @Test
    public void buildRequestJson_emptyInputReturnsNull() {
        assertNull(SubtitleTranslator.buildRequestJson(cfg(), Collections.<String>emptyList()));
        assertNull(SubtitleTranslator.buildRequestJson(null, Collections.singletonList("hi")));
    }
}
