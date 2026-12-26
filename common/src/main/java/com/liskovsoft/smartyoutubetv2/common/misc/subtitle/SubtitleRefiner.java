package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Freshtube v34.20: local, deterministic subtitle refinement (L0/L1 of the
 * "字幕精译" engine). Zero network calls, zero external API keys, zero impact
 * on video first frame.
 *
 * <p>Scope of this first release (摸着石头过河):
 * <ul>
 *   <li><b>L0 — 能不翻就不翻</b>: deterministic Simplified/Traditional Chinese
 *       mapping, so a source that only differs in script can be handled locally
 *       without wasting an online translation.</li>
 *   <li><b>L1 — 本地精校</b>: strip ASR noise markers and standalone filler
 *       words, detect the video's domain from its title, correct common ASR
 *       mishearings of proper nouns into canonical forms, and keep a per-session
 *       term-consistency map so the same term is always written the same way.</li>
 *   <li><b>降级绝不空白</b>: if cleaning leaves nothing, return the raw text.</li>
 * </ul>
 *
 * <p>Pure JVM (no Android / ExoPlayer imports) so every rule is unit-testable.
 * Bilingual two-line rendering (原文+译文) requires a second subtitle source
 * (dual-track fetch or L2 BYOK translation) and is intentionally deferred to a
 * later release — this class never fabricates a translation.</p>
 *
 * <p>Freshtube v34.23 (trial refinement): expand ASR noise markers, standalone
 * fillers and domain term tables, and add conservative punctuation / fullwidth
 * normalization for 10-foot readability. This is the common local pre-pass that
 * any future translation mode (local / BYOK / online) benefits from: cleaner
 * source text means fewer wasted tokens and more consistent term matching.
 * Still zero network, zero API keys, zero first-frame impact, 1:1 cue mapping.</p>
 */
public final class SubtitleRefiner {
    public static final int DOMAIN_GENERAL = 0;
    public static final int DOMAIN_TECH = 1;
    public static final int DOMAIN_FINANCE = 2;
    public static final int DOMAIN_MEDICAL = 3;
    public static final int DOMAIN_SPORTS = 4;

    /** Standalone ASR noise markers, e.g. [Music], (Applause), [咳嗽]. */
    private static final Pattern NOISE_MARKER = Pattern.compile(
            "(?i)[\\[\\(（【]\\s*(music(?: playing)?|applause|laughter|laughing|cough(?:ing)?|" +
            "silence|inaudible|background noise|cheering|whispering|beeping|" +
            "doorbell|knock(?:ing)?|footsteps|sigh(?:ing)?|instrumental|theme song|" +
            "static|feedback|" +
            "音乐|背景音乐|掌声|笑声|咳嗽|静音|听不清|背景噪音|欢呼|" +
            "门铃|门铃声|敲门|敲门声|脚步声|叹气|杂音)\\s*[\\]\\)）】]");

    /** Filler words removed only when they stand alone as a fragment. */
    private static final Pattern STANDALONE_FILLER = Pattern.compile(
            "(?i)^\\s*(uh+|um+|erm+|eh+|ah+|hmm+|you know|well,?|like,?|" +
            "えーと|えっと|あの|うーん|まあ|那个|就是|呃|嗯|啊|额)\\s*[,，.]?\\s*$");

    /** Repeated punctuation collapse (keep ellipsis '...' / '……' intact). */
    private static final Pattern REPEATED_PUNCT = Pattern.compile("([!！?？,，。、;；:：.])\\1{1,}");

    /** Term correction table: domain -> (mishearing lowercase -> canonical). */
    private static final Map<Integer, Map<String, String>> DOMAIN_TERMS = buildDomainTerms();

    /** Deterministic Simplified <-> Traditional mapping for common chars (L0). */
    private static final Map<Character, Character> S2T = buildS2T();
    private static final Map<Character, Character> T2S = buildT2S();

    private final Map<String, String> mTermMemory = new HashMap<>();
    private String mContextTitle = "";
    private int mDomain = DOMAIN_GENERAL;

    public SubtitleRefiner() {
    }

    /** Start a new playback session: reset term memory and infer the domain from the title. */
    public void beginSession(String title) {
        mTermMemory.clear();
        mContextTitle = title == null ? "" : title;
        mDomain = detectDomain(mContextTitle);
    }

    public int getDomain() {
        return mDomain;
    }

    public String getContextTitle() {
        return mContextTitle;
    }

    public Map<String, String> getTermMemory() {
        return Collections.unmodifiableMap(mTermMemory);
    }

    /**
     * Refine one cue's text in place (1:1 — callers keep the original cue count,
     * order and timestamp). Never returns null or blank for non-blank input.
     * Standard strength (strict = false): noise markers + proper-noun correction.
     */
    public String refine(String rawText) {
        return refine(rawText, false);
    }

    /** strict = true additionally removes standalone filler fragments. */
    public String refine(String rawText, boolean strict) {
        if (rawText == null) {
            return null;
        }
        String raw = rawText.trim();
        if (raw.isEmpty()) {
            return rawText;
        }
        String result = stripNoise(raw, strict);
        result = correctTerms(result, mDomain, mTermMemory);
        result = normalizePunctuation(result);
        // Graceful degradation: never blank the subtitle area.
        if (result.trim().isEmpty()) {
            return raw;
        }
        return result;
    }

    /**
     * v34.23: conservative punctuation / fullwidth normalization for 10-foot
     * readability. Collapses repeated punctuation (preserving ellipsis), turns
     * fullwidth ASCII letters/digits into halfwidth, and removes stray space
     * before CJK punctuation. Never alters wording or drops cues.
     */
    public static String normalizePunctuation(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // Fullwidth ASCII letters (Ａ-Ｚ, ａ-ｚ) and digits (０-９) -> halfwidth.
            if ((c >= '\uFF21' && c <= '\uFF3A') || (c >= '\uFF41' && c <= '\uFF5A')
                    || (c >= '\uFF10' && c <= '\uFF19')) {
                out.append((char) (c - 0xFEE0));
            } else {
                out.append(c);
            }
        }
        String result = out.toString();
        // Collapse repeated punctuation except a 3-dot ellipsis ("...").
        Matcher m = REPEATED_PUNCT.matcher(result);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String run = m.group();
            String first = run.substring(0, 1);
            String replacement = first.equals(".") && run.length() >= 3 ? "..." : first;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        result = sb.toString();
        // Remove stray space around CJK punctuation, e.g. "你好 ， 世界" -> "你好，世界".
        result = result.replaceAll("\\s+([，。！？：；、）】])", "$1");
        return result.replaceAll("([，。！？：；、（【])\\s+", "$1");
    }

    /** Strip noise markers (and, in strict mode, standalone fillers); keep line structure. */
    public static String stripNoise(String text) {
        return stripNoise(text, true);
    }

    public static String stripNoise(String text, boolean removeFillers) {
        if (text == null) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = NOISE_MARKER.matcher(lines[i]).replaceAll("").trim();
            line = line.replaceAll("\\s{2,}", " ");
            if (removeFillers && STANDALONE_FILLER.matcher(line).matches()) {
                line = "";
            }
            if (i > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString().replaceAll("^\n+", "").replaceAll("\n+$", "");
    }

    /** Domain inference from the video title (cheap keyword match, no network). */
    public static int detectDomain(String title) {
        if (title == null || title.isEmpty()) {
            return DOMAIN_GENERAL;
        }
        String t = title.toLowerCase(Locale.ROOT);
        if (matchesAny(t, new String[]{
                "cloudflare", "wireguard", "openai", "chatgpt", "euv", "光刻机", "半导体", "芯片",
                "api", "sdk", "kubernetes", "docker", "linux", "android", "gpu", "cpu", "ai",
                "人工智能", "大模型", "编程", "代码", "服务器", "网络", "科技", "软件", "硬件", "router", "vps"})) {
            return DOMAIN_TECH;
        }
        if (matchesAny(t, new String[]{
                "stock", "nasdaq", "bitcoin", "crypto", "finance", "invest", "etf", "fed ",
                "美联储", "股市", "基金", "财报", "通胀", "利率", "经济", "币圈", "估值"})) {
            return DOMAIN_FINANCE;
        }
        if (matchesAny(t, new String[]{
                "medical", "vaccine", "clinical", "doctor", "symptom", "gene", "protein",
                "医学", "疫苗", "临床", "症状", "基因", "蛋白", "药物", "医院", "手术"})) {
            return DOMAIN_MEDICAL;
        }
        if (matchesAny(t, new String[]{
                "football", "soccer", "basketball", "nba", "f1", "formula 1", "olympic", "match",
                "足球", "篮球", "奥运", "比赛", "联赛", "冠军", "赛车"})) {
            return DOMAIN_SPORTS;
        }
        return DOMAIN_GENERAL;
    }

    /**
     * Correct common ASR mishearings of domain proper nouns. Matches are
     * case-insensitive on the source form but the canonical spelling is used,
     * so "cloud flare" / "Cloud Flare" both become "Cloudflare". A session term
     * memory guarantees consistent spelling across cues.
     */
    public static String correctTerms(String text, int domain, Map<String, String> termMemory) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = applyTable(text, DOMAIN_TERMS.get(domain), termMemory);
        return applyTable(result, DOMAIN_TERMS.get(DOMAIN_GENERAL), termMemory);
    }

    private static String applyTable(String text, Map<String, String> table, Map<String, String> memory) {
        if (table == null || table.isEmpty()) {
            return text;
        }
        String result = text;
        String[] keys = table.keySet().toArray(new String[0]);
        // Longest keys first so "euv lithography" is matched before "euv".
        java.util.Arrays.sort(keys, (a, b) -> Integer.compare(b.length(), a.length()));
        for (String key : keys) {
            String canonical = table.get(key);
            String replaced = replaceWordIgnoreCase(result, key, canonical);
            if (!replaced.equals(result)) {
                result = replaced;
                if (memory != null) {
                    memory.put(key, canonical);
                }
            }
        }
        return result;
    }

    /** L0: deterministic Traditional <-> Simplified conversion for common chars. */
    public static String toTraditional(String s) {
        return mapChars(s, S2T);
    }

    public static String toSimplified(String s) {
        return mapChars(s, T2S);
    }

    private static String mapChars(String s, Map<Character, Character> table) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            Character mapped = table.get(c);
            out.append(mapped != null ? mapped.charValue() : c);
        }
        return out.toString();
    }

    private static boolean matchesAny(String lower, String[] keywords) {
        for (String k : keywords) {
            if (lower.contains(k)) {
                return true;
            }
        }
        return false;
    }

    /** Replace whole-word occurrences case-insensitively; returns a new String. */
    private static String replaceWordIgnoreCase(String text, String word, String replacement) {
        if (word == null || word.isEmpty()) {
            return text;
        }
        String pattern = "(?<![\\p{L}\\p{N}])" + Pattern.quote(word) + "(?![\\p{L}\\p{N}])";
        Matcher m = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static Map<Integer, Map<String, String>> buildDomainTerms() {
        Map<Integer, Map<String, String>> all = new HashMap<>();

        Map<String, String> general = new HashMap<>();
        general.put("open ai", "OpenAI");
        general.put("chat gpt", "ChatGPT");
        general.put("you tube", "YouTube");
        general.put("git hub", "GitHub");
        all.put(DOMAIN_GENERAL, general);

        Map<String, String> tech = new HashMap<>();
        tech.put("cloud flare", "Cloudflare");
        tech.put("cloudflare", "Cloudflare");
        tech.put("wire guard", "WireGuard");
        tech.put("wireguard", "WireGuard");
        tech.put("openai", "OpenAI");
        tech.put("chatgpt", "ChatGPT");
        tech.put("euv lithography", "EUV 光刻机");
        tech.put("kubernetes", "Kubernetes");
        tech.put("docker", "Docker");
        tech.put("android", "Android");
        tech.put("linux", "Linux");
        tech.put("python", "Python");
        tech.put("java script", "JavaScript");
        tech.put("javascript", "JavaScript");
        tech.put("git hub", "GitHub");
        tech.put("github", "GitHub");
        tech.put("nvidia", "NVIDIA");
        tech.put("amd", "AMD");
        tech.put("intel", "Intel");
        tech.put("tsmc", "TSMC");
        tech.put("gpt", "GPT");
        tech.put("api", "API");
        tech.put("sdk", "SDK");
        tech.put("gpu", "GPU");
        tech.put("cpu", "CPU");
        all.put(DOMAIN_TECH, tech);

        Map<String, String> finance = new HashMap<>();
        finance.put("nasdaq", "NASDAQ");
        finance.put("bitcoin", "Bitcoin");
        finance.put("ethereum", "Ethereum");
        finance.put("etf", "ETF");
        finance.put("cpi", "CPI");
        finance.put("gdp", "GDP");
        all.put(DOMAIN_FINANCE, finance);

        Map<String, String> medical = new HashMap<>();
        medical.put("covid", "COVID-19");
        medical.put("mrna", "mRNA");
        medical.put("fda", "FDA");
        medical.put("dna", "DNA");
        medical.put("rna", "RNA");
        all.put(DOMAIN_MEDICAL, medical);

        Map<String, String> sports = new HashMap<>();
        sports.put("nba", "NBA");
        sports.put("nfl", "NFL");
        sports.put("f1", "F1");
        sports.put("uefa", "UEFA");
        sports.put("fifa", "FIFA");
        all.put(DOMAIN_SPORTS, sports);
        return all;
    }

    /** Compact, verified high-frequency Simplified -> Traditional pairs. */
    private static Map<Character, Character> buildS2T() {
        Map<Character, Character> table = new HashMap<>();
        String[] pairs = {
                "万萬", "与與", "专專", "东東", "丝絲", "两兩", "严嚴", "个個", "丰豐", "临臨",
                "为為", "丽麗", "举舉", "么麼", "义義", "乌烏", "乐樂", "习習", "乡鄉", "书書",
                "买買", "乱亂", "争爭", "云雲", "亚亞", "产產", "亲親", "亿億", "仅僅", "从從",
                "仓倉", "仪儀", "们們", "价價", "众眾", "优優", "会會", "伟偉", "传傳", "伤傷",
                "伦倫", "体體", "债債", "倾傾", "储儲", "关關", "兴興", "养養", "兽獸", "冈岡",
                "册冊", "写寫", "军軍", "农農", "冲沖", "决決", "况況", "冻凍", "净淨", "准準",
                "凉涼", "减減", "凑湊", "几幾", "凤鳳", "凭憑", "凯凱", "击擊", "划劃", "刘劉",
                "则則", "刚剛", "创創", "删刪", "别別", "制制", "剂劑", "剑劍", "剧劇", "劝勸",
                "办辦", "务務", "励勵", "劲勁", "劳勞", "势勢", "勋勳", "区區", "医醫", "华華",
                "协協", "单單", "卖賣", "卫衛", "却卻", "厂廠", "厅廳", "历歷", "厉厲", "压壓",
                "厌厭", "厕廁", "厨廚", "县縣", "参參", "发發", "变變", "叙敘", "叠疊", "叶葉",
                "号號", "叹歎", "听聽", "启啟", "吴吳", "员員", "呛嗆", "呜嗚", "咏詠", "咨諮",
                "响響", "哑啞", "哗嘩", "唤喚", "嘱囑", "国國", "图圖", "圆圓", "圣聖", "场場",
                "坏壞", "块塊", "坚堅", "坛壇", "坝壩", "坟墳", "坠墜", "垄壟", "垒壘", "墙牆",
                "壮壯", "声聲", "壶壺", "处處", "备備", "复複", "够夠", "梦夢", "夹夾", "夺奪",
                "奋奮", "奖獎", "奥奧", "妆妝", "妇婦", "妈媽", "娄婁", "娱娛", "婶嬸", "婴嬰",
                "孙孫", "学學", "宁寧", "宠寵", "审審", "宪憲", "宫宮", "宽寬", "宾賓", "寝寢",
                "寿壽", "将將", "尔爾", "尘塵", "尧堯", "尽盡", "层層", "届屆", "属屬", "屡屢",
                "屿嶼", "岁歲", "岂豈", "岗崗", "岭嶺", "峡峽", "峦巒", "巅巔", "币幣", "帅帥",
                "师師", "帐帳", "帘簾", "帜幟", "带帶", "广廣", "庄莊", "庆慶", "庐廬", "库庫",
                "应應", "庙廟", "庞龐", "废廢", "张張", "弥彌", "弯彎", "归歸", "录錄", "彻徹",
                "径徑", "忆憶", "忧憂", "怀懷", "怆愴", "悦悅", "悬懸", "悯憫", "慑懾", "戏戲",
                "户戶", "执執", "扩擴", "扫掃", "扬揚", "扰擾", "折摺", "挚摯", "挣掙", "挤擠",
                "挥揮", "捞撈", "损損", "捡撿", "换換", "捣搗", "据據", "掷擲", "掺摻", "搅攪",
                "搂摟", "拥擁", "择擇", "挂掛", "挡擋", "挣掙", "拟擬", "拢攏", "拣揀", "担擔",
                "机機", "体體", "电電", "脑腦", "网網", "视視", "频頻", "数數", "据據", "显顯",
                "示示", "处處", "理理", "应應", "用用", "软軟", "件件", "硬硬", "开開", "发發"
        };
        for (String pair : pairs) {
            if (pair.length() == 2) {
                table.put(pair.charAt(0), pair.charAt(1));
            }
        }
        return table;
    }

    private static Map<Character, Character> buildT2S() {
        Map<Character, Character> table = new HashMap<>();
        for (Map.Entry<Character, Character> e : S2T.entrySet()) {
            table.put(e.getValue(), e.getKey());
        }
        return table;
    }
}
