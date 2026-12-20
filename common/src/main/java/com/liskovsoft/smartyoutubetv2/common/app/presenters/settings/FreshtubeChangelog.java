package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

/**
 * Freshtube 相对上游 SmartTube 的全部改动清单（发布说明 / 用户对比用）。
 *
 * 每个分组是一个 String[]：第 0 项为分类标题，其余为条目。
 * 显示入口位于「设置 → 关于 → Freshtube 修改清单 / 与 SmartTube 的区别」。
 *
 * 版本说明：v33.x-fq 为 Freshtube 独立版本号；基础能力合并自 v33.0-fq 之前的提交。
 */
public final class FreshtubeChangelog {
    private FreshtubeChangelog() {
    }

    public static final String TITLE = "Freshtube 修改清单 / 与 SmartTube 的区别";
    public static final String INTRO = "Freshtube 基于 SmartTube 二次开发，专注「推荐质量」。以下为相对原版的全部改动：";

    public static final String[][] GROUPS = {
            {
                    "一、推荐引擎（核心差异）",
                    "· 本地推荐过滤层：首页每条推荐先经本地规则过滤（v33.0-fq 基础）",
                    "· 频道主题标签：从 SmartTube 备份生成，用于语义去重（v33.0-fq 基础）",
                    "· 本地排序引擎：去重 / 时效 / 意图权重，减少单一频道霸屏（v33.0-fq 基础）",
                    "· 「屏蔽这类视频」：按标题关键词加入黑名单（v33.2-fq）",
                    "· 混合语言过滤：标题快筛 + 音乐豁免 + 联网字幕轨精查 + 7 天缓存（v33.4-fq）",
                    "· 语言快筛入口并入「语言/地区」设置，修复韩国 IP 覆盖语言选项（v33.7-fq）"
            },
            {
                    "二、时效性与观看状态",
                    "· 时效性：过了鉴赏期的视频不再推荐（v33.0-fq 基础）",
                    "· 睡眠 / 助眠类内容仅在夜间推荐（v33.0-fq 基础）",
                    "· 按观看状态自动判定「不感兴趣」（已看过 / 不喜欢）（v33.0-fq 基础）",
                    "· 频道限流与曝光冷却，避免重复推荐（v33.0-fq 基础）"
            },
            {
                    "三、语言与地区（三层模型）",
                    "· ① 界面语言单选：控制 App 显示文字，是下两层的缺省来源（v33.8-fq）",
                    "· ② 视频语言多选：缺省动态跟随界面语言，用于标题/音频判定（v33.8-fq）",
                    "· ③ 字幕语言多选：缺省动态跟随界面语言∪视频语言，用于字幕轨判定（v33.8-fq）",
                    "· 每层手动改过即固定，「恢复默认」可重新跟随上层；修复韩国 IP 覆盖语言选项",
                    "· 新增菜单本地化：简中/繁中/日/韩/西 五语对应，其余语言回退英文（v33.9-fq）"
            },
            {
                    "四、批量反馈与栏目管理",
                    "· 过滤词管理：设置内可增删过滤词（v33.0-fq 基础）",
                    "· 栏目级不喜欢：整行反馈并隐藏，如「歌谣曲」栏目（v33.3-fq）",
                    "· 批量不喜欢：这批视频 / 这些频道 / 这类（v33.4-fq）",
                    "· 「屏蔽这类视频」按钮/确认框明示关键词与所属栏目，消除屏蔽粒度歧义（v34.0-fq）"
            },
            {
                    "五、独立应用与品牌",
                    "· 品牌更名 Freshtube（原 FreshQueue）（v33.0-fq）",
                    "· 未登录时保留首页为启动页，便于直接体验推荐（v33.1-fq）",
                    "· 独立包名 com.freshqueue.tv，可与官方 SmartTube 并存（v33.5-fq）",
                    "· Freshtube 专属应用图标与横幅（v33.6-fq）"
            },
            {
                    "六、合规与构建（面向发布）",
                    "· 技术路线：官方 API + 本地过滤引擎 + 双 SKU 合规架构",
                    "· stplay 变体：开发版保留去广告 / SponsorBlock，上架 Google Play 版本物理剥离",
                    "· stplay flavor 从根构建注入，不改动上游 submodule，便于同步上游更新"
            }
    };
}
