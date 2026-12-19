# 频道主题离线打标管线 (P1)

给「频道」打受控主题标签，产出 `channel_topics.txt`，供 TV 客户端 `HomeFeedFilter` 做**跨栏目语义去重 / 主题限次**。

## 数据流

```
频道元数据(channels.json)
   │  离线批处理 (本脚本, Gemini)
   ▼
channel_topics.txt  ──复制到──▶  common/src/main/res/raw/channel_topics.txt
   │                                      │
   │                                      ▼
   │                          ChannelTopicTable (本地查表)
   │                                      │
   │                                      ▼
   └──────────────────────▶  HomeFeedFilter 规则7：主题限次(≤3)
```

**关键：Gemini 只在离线管线里调用，key 绝不进入 APK。** 客户端运行时只做本地文件查表，无网络、无 AI、无 key。

## 设计遵循（附件注意事项）

| 机制 | 实现 |
|---|---|
| 批处理打包 | 每批 15 条 = 1 请求，system prompt 只发一次 |
| 受控词表 | `TOPIC_VOCAB` 多选，禁止自由造词 |
| 版本化落库 | `schema_version`，变更词表后递增并全量重跑 |
| 解析校验+重试 | 校验 channelId 齐全、topic 合法，残缺项回下一轮 |
| 429 退避+断点续跑 | 按批落盘游标，区分限流/配额耗尽/地区封锁 |
| 带抖动限速 | `max(min_interval, 60/safe_rpm)` + ±15% jitter，并发=1 |
| 元数据兜底 | 简介为空回退英文标题/tags |

## 生成真实标签

> 需在有 Gemini API 访问权限的地区运行（中国大陆出口 IP 会被 Google 拒绝：`User location is not supported`）。

```bash
export GEMINI_API_KEY="你的key"          # 只从环境变量读，禁止硬编码
python3 tag_channels.py \
  --in channels.json \
  --out channel_topics.txt \
  --model gemini-3.5-flash-lite           # 以控制台实际可用模型为准
```

把产出的 `channel_topics.txt` 复制到 `common/src/main/res/raw/`，重新编译即可。

`channels.json` 格式：

```json
{"channels": [
  {"channelId": "UCxxx", "title": "频道名", "description": "简介", "titleEn": "English name", "tags": ["tag1"]}
]}
```

## 离线验证（不联网）

```bash
python3 tag_channels.py --offline-demo --out channel_topics.txt
```

用内置模拟数据验证管线与产物格式，不消耗配额。当前 `channel_topics.txt` 即由该模式生成，**标签为示例**，仅用于打通链路。

## 产物格式

```
# SmartTube-JL channel topic tags
# schema_version=1
# format: channelId<TAB>topic1,topic2,...
UCxxx	尾崎丰,J-Pop,音乐
```

## 客户端行为

- `ChannelTopicTable` 解析文件，提供 `getPrimaryTopic(channelId)`。
- `HomeFeedFilter` 规则 7：按主主题全局计数，同一主题在首页最多出现 `MAX_TOPIC_PER_HOME`(3) 次；不同频道但同主题（如同一人物的多个上传版本）会一起受限。
- 主题表为空或格式异常时，规则 7 自动跳过，不影响首页。
