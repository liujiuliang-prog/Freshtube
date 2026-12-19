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
  --model gemini-3.5-flash-lite           # 以控制台实际可用模型为准
```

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

当前仓库里的 `channel_topics.txt` 即由该模式生成的**示例标签**，仅用于打通链路。

## 已知限制

- 观看历史只含**实际看过的频道**；纯订阅但从未点开的频道不在历史里，需手工补进 `channels.json` 或用 App 备份中的分类订阅数据。
- 解析依赖 SmartTube 私有字符串格式；若上游升级改变分隔符/字段顺序，需同步调整 `export_channels.py` 的常量与索引。
- `channel_topics.txt` 需在有 Gemini 权限的地区生成真实标签后替换。
