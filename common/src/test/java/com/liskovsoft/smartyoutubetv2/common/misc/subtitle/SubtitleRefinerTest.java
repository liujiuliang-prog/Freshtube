package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SubtitleRefinerTest {

    @Test
    public void stripNoise_removesMusicAndApplauseMarkers() {
        assertEquals("Let's begin.", SubtitleRefiner.stripNoise("[Music] Let's begin."));
        assertEquals("Thank you.", SubtitleRefiner.stripNoise("Thank you. [Applause]"));
        assertEquals("Hello", SubtitleRefiner.stripNoise("(Laughter) Hello"));
        assertEquals("开始吧", SubtitleRefiner.stripNoise("[音乐] 开始吧"));
    }

    @Test
    public void stripNoise_removesStandaloneFillersButKeepsEmbedded() {
        assertEquals("", SubtitleRefiner.stripNoise("uh"));
        assertEquals("", SubtitleRefiner.stripNoise("Um,"));
        assertEquals("", SubtitleRefiner.stripNoise("えーと"));
        // Embedded filler inside a real sentence must survive.
        assertEquals("well I think so", SubtitleRefiner.stripNoise("well I think so").trim());
    }

    @Test
    public void stripNoise_keepsInteriorLineBreaks() {
        assertEquals("First line\n\nSecond line",
                SubtitleRefiner.stripNoise("[Music]\nFirst line\n\nSecond line\n[Applause]"));
    }

    @Test
    public void domainDetection_identifiesTechFinanceMedicalSports() {
        assertEquals(SubtitleRefiner.DOMAIN_TECH, SubtitleRefiner.detectDomain("EUV 光刻机与半导体"));
        assertEquals(SubtitleRefiner.DOMAIN_TECH, SubtitleRefiner.detectDomain("Cloudflare and WireGuard setup"));
        assertEquals(SubtitleRefiner.DOMAIN_FINANCE, SubtitleRefiner.detectDomain("美联储利率与股市"));
        assertEquals(SubtitleRefiner.DOMAIN_MEDICAL, SubtitleRefiner.detectDomain("mRNA 疫苗临床"));
        assertEquals(SubtitleRefiner.DOMAIN_SPORTS, SubtitleRefiner.detectDomain("NBA 决赛"));
        assertEquals(SubtitleRefiner.DOMAIN_GENERAL, SubtitleRefiner.detectDomain("一只猫的日常"));
    }

    @Test
    public void correctTerms_fixesAsrMishearingsInTechDomain() {
        String out = SubtitleRefiner.correctTerms(
                "We use cloud flare with wire guard.",
                SubtitleRefiner.DOMAIN_TECH, new HashMap<String, String>());
        assertEquals("We use Cloudflare with WireGuard.", out);
    }

    @Test
    public void correctTerms_caseInsensitiveAndWordBounded() {
        String out = SubtitleRefiner.correctTerms(
                "CLOUD FLARE and cloudflare, but not cloudflares",
                SubtitleRefiner.DOMAIN_TECH, new HashMap<String, String>());
        assertEquals("Cloudflare and Cloudflare, but not cloudflares", out);
    }

    @Test
    public void correctTerms_recordsTermMemory() {
        Map<String, String> memory = new HashMap<>();
        SubtitleRefiner.correctTerms("cloud flare is fast", SubtitleRefiner.DOMAIN_TECH, memory);
        assertEquals("Cloudflare", memory.get("cloud flare"));
    }

    @Test
    public void refine_gracefulDegradation_neverBlanksOnNoiseOnly() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("EUV 光刻机");
        // Only noise -> would be empty after strip, must fall back to raw.
        assertEquals("[Music]", refiner.refine("[Music]"));
    }

    @Test
    public void refine_combinesNoiseAndTermCorrection() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("Cloudflare 教程");
        assertEquals("Cloudflare is great.", refiner.refine("[Music] cloud flare is great."));
    }

    @Test
    public void refine_nullInputReturnsNull() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("test");
        assertEquals(null, refiner.refine(null));
    }

    @Test
    public void beginSession_resetsDomainAndMemory() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("EUV 光刻机");
        assertEquals(SubtitleRefiner.DOMAIN_TECH, refiner.getDomain());
        refiner.refine("cloud flare");
        assertTrue(refiner.getTermMemory().containsKey("cloud flare"));
        refiner.beginSession("一只猫");
        assertEquals(SubtitleRefiner.DOMAIN_GENERAL, refiner.getDomain());
        assertTrue(refiner.getTermMemory().isEmpty());
    }

    @Test
    public void strictMode_removesStandaloneFillers_standardKeepsThem() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("test");
        String raw = "[Music]\nUm,\nHello world";
        // Standard keeps standalone filler "Um," but strips [Music].
        assertEquals("Um,\nHello world", refiner.refine(raw, false));
        // Strict additionally strips the standalone filler.
        assertEquals("Hello world", refiner.refine(raw, true));
    }

    @Test
    public void traditionalSimplifiedMapping_isDeterministic() {
        assertEquals("光刻机", SubtitleRefiner.toSimplified("光刻機"));
        assertEquals("光刻機", SubtitleRefiner.toTraditional("光刻机"));
        assertEquals("我们", SubtitleRefiner.toSimplified("我們"));
        assertEquals("华为", SubtitleRefiner.toSimplified("華為"));
    }

    // ---- v34.23 trial refinement ----

    @Test
    public void v23_noiseMarker_fullwidthBracketsAndAmbience() {
        assertEquals("Let's go.", SubtitleRefiner.stripNoise("【音乐】Let's go."));
        assertEquals("Hello", SubtitleRefiner.stripNoise("（掌声）Hello"));
        assertEquals("Look!", SubtitleRefiner.stripNoise("[Doorbell] Look!"));
        assertEquals("OK", SubtitleRefiner.stripNoise("[敲门声] OK"));
    }

    @Test
    public void v23_strictMode_chineseStandaloneFillers() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("test");
        assertEquals("开始吧", refiner.refine("[Music]\n嗯\n开始吧", true));
        // Standard mode keeps standalone Chinese filler.
        assertEquals("嗯\n开始吧", refiner.refine("[Music]\n嗯\n开始吧", false));
    }

    @Test
    public void v23_normalizePunctuation_collapseRepeatsAndFullwidthAscii() {
        assertEquals("Really!", SubtitleRefiner.normalizePunctuation("Really!!!"));
        assertEquals("Wait?", SubtitleRefiner.normalizePunctuation("Wait???"));
        assertEquals("Wait...", SubtitleRefiner.normalizePunctuation("Wait...."));
        assertEquals("Wait...", SubtitleRefiner.normalizePunctuation("Wait..."));
        assertEquals("A1", SubtitleRefiner.normalizePunctuation("Ａ１"));
        assertEquals("你好，世界", SubtitleRefiner.normalizePunctuation("你好 ， 世界"));
        assertEquals("OK！", SubtitleRefiner.normalizePunctuation("OK！！！"));
    }

    @Test
    public void v23_normalizePunctuation_preservesEllipsisAndSinglePunct() {
        assertEquals("你好……", SubtitleRefiner.normalizePunctuation("你好……"));
        assertEquals("Hello, world.", SubtitleRefiner.normalizePunctuation("Hello, world."));
    }

    @Test
    public void v23_domainTerms_expandedButNoFalsePositivesOnCommonWords() {
        String tech = SubtitleRefiner.correctTerms(
                "We use python and kubernetes with nvidia gpu.",
                SubtitleRefiner.DOMAIN_TECH, new HashMap<String, String>());
        assertEquals("We use Python and Kubernetes with NVIDIA GPU.", tech);
        // Common English words must not be mangled just because they appear in a term key.
        assertEquals("He hurt his arm and fed the dog.", SubtitleRefiner.correctTerms(
                "He hurt his arm and fed the dog.",
                SubtitleRefiner.DOMAIN_TECH, new HashMap<String, String>()));
        assertEquals("He hurt his arm and fed the dog.", SubtitleRefiner.correctTerms(
                "He hurt his arm and fed the dog.",
                SubtitleRefiner.DOMAIN_FINANCE, new HashMap<String, String>()));
    }

    @Test
    public void v23_refine_combinedPipeline_andDegradeNeverBlank() {
        SubtitleRefiner refiner = new SubtitleRefiner();
        refiner.beginSession("Kubernetes 教程");
        assertEquals("Python\nKubernetes！", refiner.refine("[Music]\npython\nkubernetes！！！", true));
        // Noise-only still degrades to raw, never blank.
        assertEquals("[背景音乐]", refiner.refine("[背景音乐]", true));
    }
}
