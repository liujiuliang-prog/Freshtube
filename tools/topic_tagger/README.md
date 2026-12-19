# 频道主题离线打标管线 (P1)

给「频道」打受控主题标签，产出 `channel_topics.txt`，供 TV 客户端 `HomeFeedFilter` 做**跨栏目语义去重 / 主题限次**。

## 完整数据流（端到端）

```
① TV 上用 SmartTube 自带「备份」功能导出 SmartTubeBackup.zip
   │
   ▼
② export_channels.py  ← 自动解析观看历史，提取频道
   │   输出 channels.json
   ▼
③ tag_channels.py  ← 离线 Gemini 批处理打标（受控词表）
   │   输出 channel_topics.txt
   ▼
④ 复制到 common/src/main/res/raw/channel_topics.txt
   │
   ▼
⑤ ChannelTopicTable (本地查表) → HomeFeedFilter 规则7：主题限次(≤3)
```

**关键：Gemini 只在离线管线里调用，key 绝不进入 APK。** 客户端运行时只做本地文件查表，无网络、无 AI、无 key。

---

## 步骤① 导出 SmartTube 备份

在电视上打开 SmartTube → 设置 → 备份/恢复 → **备份**，生成 `SmartTubeBackup.zip`，传到电脑。备份里包含观看历史（`shared_prefs/*.xml` 的 `state_updater_data`）。

## 步骤② 自动导出频道清单

```bash
python3 export_channels.py --zip SmartTubeBackup.zip --out channels.json
```

原理（依据 SmartTube 源码的私有格式）：
- 解压 zip → 读 `shared_prefs/*.xml` → 提取 `*_state_updater_data`
- 三层分隔符解析：`&si;`（多条历史）→ `&sf;`（字段）→ `&vi;`（Video 内字段）
- 取 Video 字段 `[6]=channelId`、`[14]=secondTitle(频道名)`、`[2]=title`，按 channelId 去重聚合
- 自动处理 XML 转义、多 profile 前缀、无 channelId 的条目

**增量合并**（保留上次结果，追加新频道）：

```bash
python3 export_channels.py --zip SmartTubeBackup.zip --out channels.json \
    --merge old_channels.json
```

也可手工编辑 `channels.json` 补充订阅频道（`description` 字段会作为打标兜底文本）。

`channels.json` 格式：

```json
{"channels": [
  {"channelId": "UCxxx", "title": "频道名", "description": "简介/样例标题"}
]}
```

## 步骤③ 离线打标

> 需在有 Gemini API 访问权限的地区运行（中国大陆出口 IP 会被 Google 拒绝：`User location is not supported`）。

```bash
export GEMINI_API_KEY="你的key"          # 只从环境变量读，禁止硬编码
python3 tag_channels.py \
  --in channels.json \
  --out channel_topics.txt \
  --model gemini-flash-lite-latest        # 稳定别名，自动指向最新 flash-lite
```

### 通过代理出海（出口 IP 不在支持地区时）

脚本底层用 `urllib`，会自动读取标准 `HTTPS_PROXY` 环境变量。若你有一个合规的海外 HTTP/SOCKS 代理，直接注入即可，无需改代码：

```bash
export HTTPS_PROXY="http://127.0.0.1:10809"   # 或 socks5://host:port
export GEMINI_API_KEY="你的key"
python3 tag_channels.py --in channels.json --out channel_topics.txt \
  --model gemini-flash-lite-latest
```

- VLESS / Trojan / SS 等协议需先在本机跑一个客户端（如 Xray-core）转成 HTTP/SOCKS 代理，再把其监听地址填给 `HTTPS_PROXY`。
- 若代理出口证书被中间设备替换导致 TLS 校验失败，用支持 `allowInsecure` 的客户端版本处理；**key 与代理凭证都只从环境变量读取，绝不写入仓库**。
- 实测：沙箱出口经 VLESS→HTTP 代理转为美国出口后，Gemini 调用正常；长连接偶发 `RemoteDisconnected` 时，脚本的退避+断点续跑会跳过已完成批次，重跑即可续上。

## 步骤④ 内置到 App

把 `channel_topics.txt` 复制到 `common/src/main/res/raw/`，重新编译即可。

## 步骤⑤ 客户端行为（自动）

- `ChannelTopicTable` 解析文件，提供 `getPrimaryTopic(channelId)`。
- `HomeFeedFilter` 规则 7：按主主题全局计数，同一主题在首页最多出现 `MAX_TOPIC_PER_HOME`(3) 次；不同频道但同主题（如同一人物的多个上传版本）会一起受限。
- 主题表为空或格式异常时，规则 7 自动跳过，不影响首页。

---

## 打标管线设计（遵循附件注意事项）

| 机制 | 实现 |
|---|---|
| 批处理打包 | 每批 15 条 = 1 请求，system prompt 只发一次 |
| 受控词表 | `TOPIC_VOCAB` 多选，禁止自由造词 |
| 版本化落库 | `schema_version`，变更词表后递增并全量重跑 |
| 解析校验+重试 | 校验 channelId 齐全、topic 合法，残缺项回下一轮 |
| 429 退避+断点续跑 | 按批落盘游标，区分限流/配额耗尽/地区封锁 |
| 带抖动限速 | `max(min_interval, 60/safe_rpm)` + ±15% jitter，并发=1 |
| 元数据兜底 | 简介为空回退英文标题/tags |

## 离线验证（不联网、不需要备份/API key）

```bash
# 验证打标管线与产物格式
python3 tag_channels.py --offline-demo --out channel_topics.txt
```

`--offline-demo` 仅用于验证管线与产物格式。当前仓库里的 `channel_topics.txt` 是**真实标签**：由一份 SmartTube 备份 zip 经 `export_channels.py` 导出 210 个频道，再通过 Gemini（`gemini-flash-lite-latest`）真实打标生成，共 209 个有效频道标签。

## 已知限制

- 观看历史只含**实际看过的频道**；纯订阅但从未点开的频道不在历史里，需手工补进 `channels.json` 或用 App 备份中的分类订阅数据。
- 解析依赖 SmartTube 私有字符串格式；若上游升级改变分隔符/字段顺序，需同步调整 `export_channels.py` 的常量与索引。
- `channel_topics.txt` 为一次性快照：新订阅/新观看的频道不会自动进入标签表，需定期用更新的备份 zip 重跑步骤①②并替换。
- 标签质量依赖受控词表覆盖度；词表里没有的主题（如非常冷门的垂类）会被归到最接近的标签或漏标，可按实际内容调整 `TOPIC_VOCAB` 并递增 `schema_version` 全量重跑。

---

## 附：首页推荐时机规则（P2，客户端运行时）

与上面的离线打标（P1，构建期）不同，P2 是 `HomeFeedFilter` 在首页渲染前的**纯本地**过滤，无网络、无 AI、无 key。实现见 `RecommendTimingData`（prefs）与 `HomeFeedFilter` 规则 8/9/10。

| 规则 | 行为 | 默认参数 | 配置项 |
|---|---|---|---|
| 时效性（鉴赏期） | 视频发布超过 N 天不再推荐；发布时间未知则**保留**（不误杀） | N = 30 天 | `setAppreciationDays` / `setFreshnessEnabled` |
| 睡眠内容夜间限定 | 标题/作者命中睡眠关键词（助眠/入睡/sleep/白噪音/ASMR 等）时，仅在夜间窗口推荐 | 21:00–次日 07:00 | `setNightStartHour`/`setNightEndHour`/`setSleepNightEnabled`/`setSleepKeywords` |
| 偏好语言（规则10） | 标题文字语言与用户语言明确不符时不推荐；识别不出/歧义则**保留** | 开启 | `setLangFilterEnabled` |

实现要点：

- 发布时间优先取 `MediaItem.getPublishedDate()`（unix ms，RSS 场景有值）；首页推荐流该值常为 0，回退解析 `getProductionDate()` 的相对时间文本（`3天前` / `3 days ago` / `3日前` / `1か月前` 等中英日格式）。解析不出返回 -1，规则**放过**该视频。
- 夜间窗口支持跨午夜（start > end）；`Calendar.HOUR_OF_DAY` 取设备本地时间。
- 三条规则在**去重与频道/主题限次之前**执行，被过滤的视频不占用任何配额。
- 参数通过 `AppPrefs` 持久化，带默认值；目前无设置 UI，后续可在设置页调用 `RecommendTimingData.instance(ctx).setXxx()` 暴露给用户。
- 单测：`RecommendTimingDataTest`（相对时间解析、跨午夜时段、睡眠关键词、语言检测/匹配），纯 JVM 运行。

**偏好语言规则局限（重要）**：首页推荐列表 API **不返回视频语言字段**（音轨/字幕语言只在点开播放、单独请求 `VideoInfo` 后才有，逐条请求会拖垮首页）。因此规则10 只能用**标题文字的 Unicode 区块**做启发式判断：假名→日语、谚文→韩语、汉字（无假名）→中文、纯拉丁字母→`latin`。为减少误杀，采取保守策略：标题识别不出（纯数字/符号）、用户语言未设置、拉丁语系标题（无法区分 en/de/fr）、日语用户遇到纯汉字标题——一律**保留**。该规则仅作用于首页推荐，订阅/搜索不受影响。

> 注意：这些是产品规则默认值，非大厂官方规范；鉴赏期与夜间时段按当前需求设定，可随时调整。

### 过滤词与屏蔽频道的作用域

| 功能 | 存储 | 作用域 | 管理入口 |
|---|---|---|---|
| 过滤词（关键词） | `BlockedTopicData` | **仅首页推荐**：`HomeFeedFilter` 规则3 匹配标题/作者；订阅、搜索不受影响 | 设置 → 常规 → `Manage filtered words`：可手动添加/删除任意关键词；视频菜单"不感兴趣"也会把作者/标题加入该词表 |
| 屏蔽频道 | `BlockedChannelData` | **全局**：`VideoGroup.add()`（首页/订阅/搜索/频道/历史通用）+ 首页规则2 + 播放页连播，被屏蔽频道在所有页面隐藏 | 视频菜单"屏蔽频道"；设置 → 侧栏分区可显示"已屏蔽频道"页 |

- 过滤词命中判断为**子串匹配**（大小写不敏感），关键词越短越容易命中，添加时留意。
- 屏蔽频道按 SmartTube 既有行为"频道永不显示"处理，历史页同样隐藏；无需改动历史加载逻辑（`appendLocalHistory` 也走 `VideoGroup.add()`）。

### "不感兴趣"按观看状态自动判断（P2）

视频菜单 `Not interested`（不感兴趣）现在会根据该视频的观看进度自动分流，避免"看过"被误当成"不喜欢"而污染过滤词表：

| 观看状态 | 判定 | 行为 |
|---|---|---|
| 已看过：播放 >95%（看完）或 ==10%（点开即关的哨兵值，与 `VideoGroup.isWatchedSuggestion` 一致） | 视为"已看过" | 标记已看完（`updateHistory` + `markFullyViewed` + `VideoStateService.save` + `Playlist.sync`），从推荐流移除，**不写入过滤词** |
| 未看过 | 真正的"不喜欢" | 走原有 YouTube 反馈流程，并把作者/标题写入 `BlockedTopicData` 过滤词 |

- 判定逻辑为纯静态方法 `RecommendTimingData.isAlreadyWatched(float percentWatched)`，无 Android 依赖，单测覆盖边界。
- 设计原因：看过一个视频 ≠ 不喜欢这个频道；若把已看视频的作者加入过滤词，会导致同频道其他没看过的视频也被隐藏。
