#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SmartTube-JL 频道主题离线打标管线 (P1)

用途：给「频道」打受控主题标签，产出 channel_topics.txt，供 TV 客户端
      HomeFeedFilter 做跨栏目语义去重 / 主题限次。纯离线运行，产物内置进 App，
      Gemini key 绝不进入客户端 APK。

设计遵循附件《GEMINI_FREE_keys.txt》注意事项：
  * 批处理打包：每批 10~20 条频道 = 1 次请求，system prompt 只发一次 (§2)
  * 受控词表：只从 TOPIC_VOCAB 多选，禁止模型自由造词 (§3.1)
  * 版本化落库：记录 schema_version，按 (channelId, schema_version) 增量处理 (§3.2)
  * 解析校验 + 重试：校验 channelId 齐全、topic 合法，残缺项回下一轮 (§3.3)
  * 429 退避 + 断点续跑：区分瞬时限流与日配额耗尽，记下游标续跑 (§2/§3)
  * 带抖动限速：max(min_interval, 60/safe_rpm) + ±15% jitter，并发=1 (§23-40)
  * 元数据兜底：输入用频道名 + 简介；简介为空时回退英文/标签 (§11)

安全：
  * key 只从环境变量 GEMINI_API_KEY 读取，禁止硬编码进代码或提交。
  * 输出产物不含任何 key。

用法：
    export GEMINI_API_KEY="你的key"
    python3 tag_channels.py --in channels.json --out channel_topics.txt

    # 离线演示（不联网，用内置模拟打标结果验证管线与产物格式）
    python3 tag_channels.py --offline-demo --out channel_topics.txt

channels.json 格式：
    {
      "channels": [
        {"channelId": "UCxxx", "title": "频道名",
         "description": "可选简介", "titleEn": "可选英文名", "tags": ["可选标签"]}
      ]
    }
"""

import argparse
import json
import os
import random
import re
import sys
import time
import urllib.error
import urllib.request

# ---------------------------------------------------------------------------
# 受控词表 (§3.1 固定 Tag 词表)：模型只能从中多选，不得自由造词。
# 可按你的实际主题体系调整；调整后请递增 SCHEMA_VERSION 并全量重跑。
# ---------------------------------------------------------------------------
TOPIC_VOCAB = [
    "音乐", "电影", "电视剧", "动漫", "游戏", "体育", "科技", "数码",
    "新闻", "知识", "教育", "生活", "美食", "旅行", "时尚", "搞笑",
    "影视解说", "音乐现场", "古典音乐", "J-Pop", "摇滚", "电子音乐",
    "尾崎丰", "日本流行音乐", "历史", "纪录片", "访谈", "Programming",
]

SCHEMA_VERSION = 1
DEFAULT_MODEL = "gemini-3.5-flash-lite"     # 支持地区请以控制台实际可用模型为准（模型会迭代，可用 --model 覆盖）
API_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"

BATCH_SIZE = 15          # §2: 10~20 条/请求
SAFE_RPM = 10            # 免费层保守值，按控制台实际配额调整
MIN_INTERVAL = 2.0       # 秒，最小间隔
MAX_RETRY = 5            # 单批最大重试
STATE_FILE = ".tagger_state.json"           # 断点续跑游标 (§3.3)

SYSTEM_PROMPT = """你是内容分类助手。给定一组 YouTube 频道信息，为每个频道打主题标签。
严格要求：
1. 只能从下列受控词表中选择 1~3 个标签，禁止创造词表外的标签：
{vocab}
2. 以 JSON 数组返回，数组长度与输入频道数完全一致，顺序一一对应。
3. 每个元素格式：{{"channelId": "<原样返回输入的channelId>", "topics": ["标签1","标签2"]}}
4. 只输出 JSON，不要任何解释文字、不要 markdown 代码块。
""".format(vocab="、".join(TOPIC_VOCAB))


def log(msg):
    print("[tagger] " + str(msg), file=sys.stderr, flush=True)


# ---------------------------------------------------------------------------
# 元数据兜底 (§11)：简介为空时回退英文标题 / tags，避免打标空泛。
# ---------------------------------------------------------------------------
def build_channel_text(ch):
    parts = [ch.get("title") or ""]
    desc = ch.get("description") or ""
    if desc.strip():
        parts.append(desc[:200])
    else:
        # 回退：英文标题 + 自定义标签，避免中文简介为空导致空泛
        if ch.get("titleEn"):
            parts.append(ch["titleEn"][:200])
        if ch.get("tags"):
            parts.append(" ".join(ch["tags"][:10]))
    return " | ".join(p for p in parts if p).strip()


def call_gemini(api_key, model, batch, timeout=60):
    """单次请求：一批频道 -> 受控标签 JSON 数组。返回 (parsed_list, error_str)。"""
    payload = {
        "systemInstruction": {"parts": [{"text": SYSTEM_PROMPT}]},
        "contents": [{"parts": [{
            "text": "频道列表(JSON)：\n" + json.dumps(batch, ensure_ascii=False)
        }]}],
        "generationConfig": {"temperature": 0.0, "responseMimeType": "application/json"},
    }
    url = API_ENDPOINT.format(model=model) + "?key=" + api_key
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})

    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
        text = body["candidates"][0]["content"]["parts"][0]["text"]
        # 容错：去掉可能的代码块围栏
        text = re.sub(r"^```(?:json)?\s*|\s*```$", "", text.strip())
        return json.loads(text), None
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "ignore")[:500]
        return None, "HTTP {}: {}".format(e.code, detail)
    except Exception as e:  # noqa: BLE001 - 离线工具，宽泛捕获便于诊断
        return None, "{}: {}".format(type(e).__name__, e)


def is_persistent_quota_error(err_str):
    """区分瞬时限流(429/5xx)与日配额耗尽/地区封锁，返回 True 表示应停跑。"""
    if not err_str:
        return False
    low = err_str.lower()
    # 地区封锁 / 模型不可用 / 配额耗尽：重试无意义，停跑
    if "location is not supported" in low or "failed_precondition" in low:
        return True
    if "quota" in low and ("exceeded" in low or "day" in low):
        return True
    if "api key" in low and ("invalid" in low or "not valid" in low):
        return True
    # 模型下线/不存在：重试无意义，应停跑并提示换 --model
    if "no longer available" in low or "not found" in low or "not_found" in low:
        return True
    return False


def validate_result(batch, parsed):
    """§3.3 解析校验：channelId 齐全 + topic 全在词表内。返回 (valid_map, bad_ids)。"""
    valid_map, bad_ids = {}, []
    id_to_input = {c["channelId"]: c for c in batch}
    vocab = set(TOPIC_VOCAB)
    if not isinstance(parsed, list):
        return {}, [c["channelId"] for c in batch]
    for entry in parsed:
        if not isinstance(entry, dict):
            continue
        cid = entry.get("channelId")
        topics = entry.get("topics")
        if cid not in id_to_input or not isinstance(topics, list):
            continue
        cleaned = [t for t in topics if t in vocab]
        if not cleaned:
            bad_ids.append(cid)
            continue
        valid_map[cid] = cleaned[:3]
    for c in batch:
        if c["channelId"] not in valid_map and c["channelId"] not in bad_ids:
            bad_ids.append(c["channelId"])
    return valid_map, bad_ids


def load_state(path):
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as f:
                return json.load(f)
        except Exception:  # noqa: BLE001
            pass
    return {"schema_version": SCHEMA_VERSION, "done": {}, "cursor": 0}


def save_state(path, state):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(state, f, ensure_ascii=False, indent=2)


def write_output(path, done):
    """产物：每行 channelId<TAB>topic1,topic2...  零依赖、客户端易解析。"""
    lines = [
        "# SmartTube-JL channel topic tags",
        "# schema_version={}".format(SCHEMA_VERSION),
        "# format: channelId<TAB>topic1,topic2,...",
    ]
    for cid in sorted(done.keys()):
        topics = done[cid]
        lines.append("{}\t{}".format(cid, ",".join(topics)))
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    log("wrote {} channels -> {}".format(len(done), path))


# ---------------------------------------------------------------------------
# 离线演示：内置模拟打标结果，验证管线与产物格式，不联网、不消耗配额。
# ---------------------------------------------------------------------------
DEMO_CHANNELS = [
    {"channelId": "UCdemo_ozaki01", "title": "尾崎丰音乐档案馆"},
    {"channelId": "UCdemo_ozaki02", "title": "尾崎豊 - Yutaka Ozaki 高清修复"},
    {"channelId": "UCdemo_jpop01", "title": "日本流行音乐速递"},
    {"channelId": "UCdemo_live01", "title": "Live House 现场收藏"},
    {"channelId": "UCdemo_tech01", "title": "科技杂谈 TechTalk"},
    {"channelId": "UCdemo_code01", "title": "Programming 编程课堂"},
    {"channelId": "UCdemo_game01", "title": "游戏解说研究所"},
    {"channelId": "UCdemo_movie01", "title": "电影解说大师"},
    {"channelId": "UCdemo_doc01", "title": "历史纪录片频道"},
]
DEMO_TAGS = {
    "UCdemo_ozaki01": ["尾崎丰", "J-Pop", "音乐"],
    "UCdemo_ozaki02": ["尾崎丰", "J-Pop", "音乐现场"],
    "UCdemo_jpop01": ["日本流行音乐", "J-Pop", "音乐"],
    "UCdemo_live01": ["音乐现场", "摇滚", "音乐"],
    "UCdemo_tech01": ["科技", "数码", "知识"],
    "UCdemo_code01": ["Programming", "教育", "科技"],
    "UCdemo_game01": ["游戏", "游戏解说", "搞笑"],
    "UCdemo_movie01": ["影视解说", "电影"],
    "UCdemo_doc01": ["纪录片", "历史"],
}


def run_offline_demo(out_path):
    log("OFFLINE DEMO mode (no network, simulated tagging)")
    # Simulation of the two '尾崎丰' channels: same topic, strong de-dup candidate.
    state = {"schema_version": SCHEMA_VERSION, "done": dict(DEMO_TAGS), "cursor": len(DEMO_CHANNELS)}
    state_path = out_path + STATE_FILE
    save_state(state_path, state)
    write_output(out_path, state["done"])
    log("demo done. Note: tags are SAMPLES — run with GEMINI_API_KEY in a supported region for real tags.")


def run(args, api_key):
    with open(args.input, "r", encoding="utf-8") as f:
        channels = json.load(f)["channels"]
    state_path = args.output + STATE_FILE
    state = load_state(state_path)
    if state.get("schema_version") != SCHEMA_VERSION:
        log("schema version changed -> full rebuild")
        state = {"schema_version": SCHEMA_VERSION, "done": {}, "cursor": 0}

    channels = [c for c in channels if c.get("channelId")]
    total = len(channels)
    # 增量：只处理未完成的频道 (§3.2)
    pending = [c for c in channels if c["channelId"] not in state["done"]]
    log("total={} done={} pending={}".format(total, len(state["done"]), len(pending)))

    batch_size = max(1, min(args.batch_size, 20))
    base_delay = max(MIN_INTERVAL, 60.0 / max(1, args.safe_rpm))
    i = 0
    while i < len(pending):
        batch = pending[i:i + batch_size]
        # §2: 精简输入，只传必要字段，省 token
        slim = [{"channelId": c["channelId"], "text": build_channel_text(c)} for c in batch]
        parsed = None
        err = None
        for attempt in range(MAX_RETRY):
            parsed, err = call_gemini(api_key, args.model, slim, timeout=args.timeout)
            if parsed is not None:
                break
            if is_persistent_quota_error(err):
                log("FATAL non-retryable error: {}. Stopping; state saved for resume.".format(err))
                save_state(state_path, state)
                write_output(args.output, state["done"])
                return 2
            # §2/§3: 429/5xx 指数退避 15s -> 30s -> 60s (含抖动)
            backoff = min(60, 15 * (2 ** attempt)) * random.uniform(0.85, 1.15)
            log("batch {} attempt {} failed: {}. backoff {:.1f}s".format(i, attempt + 1, err, backoff))
            time.sleep(backoff)

        if parsed is None:
            log("batch {} exhausted retries; will resume from cursor next run".format(i))
            save_state(state_path, state)
            write_output(args.output, state["done"])
            return 3

        valid, bad = validate_result(slim, parsed)
        state["done"].update(valid)
        state["cursor"] = i + len(batch)
        save_state(state_path, state)   # §3.3 断点续跑：每批落盘
        log("batch {}-{}: ok={} bad={}".format(i, i + len(batch), len(valid), len(bad)))
        i += len(batch)

        # §2: 带抖动的基础间隔，避免多个任务同一秒打请求
        if i < len(pending):
            delay = base_delay * random.uniform(0.85, 1.15)
            time.sleep(delay)

    write_output(args.output, state["done"])
    log("ALL DONE: {} channels tagged".format(len(state["done"])))
    return 0


def main():
    ap = argparse.ArgumentParser(description="SmartTube-JL channel topic tagger (offline)")
    ap.add_argument("--in", dest="input", help="input channels.json")
    ap.add_argument("--out", dest="output", default="channel_topics.txt", help="output txt path")
    ap.add_argument("--model", default=DEFAULT_MODEL, help="Gemini model id")
    ap.add_argument("--batch-size", type=int, default=BATCH_SIZE, help="10~20 recommended")
    ap.add_argument("--safe-rpm", type=int, default=SAFE_RPM, help="conservative RPM")
    ap.add_argument("--timeout", type=int, default=60, help="per-request timeout seconds")
    ap.add_argument("--offline-demo", action="store_true", help="simulate tagging, no network")
    args = ap.parse_args()

    if args.offline_demo:
        run_offline_demo(args.output)
        return 0

    if not args.input:
        ap.error("--in is required unless --offline-demo is used")
    api_key = os.environ.get("GEMINI_API_KEY")
    if not api_key:
        log("ERROR: set GEMINI_API_KEY environment variable. Never hardcode the key.")
        return 1
    return run(args, api_key)


if __name__ == "__main__":
    sys.exit(main())
