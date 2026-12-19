#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
从 SmartTube 备份 zip 自动导出频道清单 (P1 配套工具)

用户在 TV 上用 SmartTube 自带的「备份」功能导出 SmartTubeBackup.zip，
本脚本解析其中的观看历史，自动提取出现过的频道，生成 channels.json，
直接喂给 tag_channels.py 打标。全程离线、不联网、不需要 AI key。

数据来源与格式（依据 SmartTube 源码与真实备份样本）：
  * 观看历史：备份 zip 内 files/app_prefs/<profile>_state_updater_data（独立文件，
    非 SharedPreferences XML）。anonymous 账号为 anonymous_state_updater_data。
  * 文件编码 (Helpers.merge/split, 无转义, 固定分隔符):
      state_updater_data = state &si; state &si; ...        (VideoStateService.DELIM)
      state = videoStr &sf; positionMs &sf; durationMs &sf; speed   (State.DELIM)
      videoStr = f0 &vi; f1 &vi; ... &vi; f22              (Helpers.OBJ_DELIM)
        Video 字段索引 (Video.toString / fromString):
          [2]=title  [6]=channelId  [14]=secondTitle(频道名)  [17]=metadataTitle
  * 兼容：老版本/某些备份把数据放在 shared_prefs/*.xml 的
    <profile>_state_updater_data string 里，本脚本两者都支持。
  * 分类订阅（可选）：files/yt_service_prefs/<profile>_channel_group_data，
    本脚本尽力而为地提取其中的 channelId；拿不到不影响主流程。

用法：
    python3 export_channels.py --zip SmartTubeBackup.zip --out channels.json

    # 同时合并一个已有的 channels.json（增量）
    python3 export_channels.py --zip SmartTubeBackup.zip --out channels.json \
        --merge existing_channels.json

输出 channels.json 格式（与 tag_channels.py 输入一致）：
    {"channels": [{"channelId": "UCxxx", "title": "频道名", "description": "..."}]}
"""

import argparse
import html
import json
import os
import re
import sys
import zipfile

# 与 SmartTube 源码一致的分隔符
DELIM_STATE = "&si;"   # VideoStateService.DELIM
DELIM_FIELD = "&sf;"   # VideoStateService.State.DELIM
DELIM_VIDEO = "&vi;"   # Helpers.OBJ_DELIM

STATE_KEY_SUFFIX = "state_updater_data"

# Video 字段索引
IDX_TITLE = 2
IDX_CHANNEL_ID = 6
IDX_SECOND_TITLE = 14
IDX_METADATA_TITLE = 17


def log(msg):
    print("[export] " + str(msg), file=sys.stderr, flush=True)


def extract_string_entries(xml_text):
    """解析 SharedPreferences XML 的 <string name="k">v</string>，返回 {k: v}。"""
    result = {}
    # Android SharedPreferences XML: <string name="key">value</string>
    for m in re.finditer(r'<string\s+name="([^"]+)"\s*>(.*?)</string>', xml_text, re.S):
        key, raw_val = m.group(1), m.group(2)
        # XML 实体反转义 (&amp; &lt; &gt; &quot; &apos;)
        result[key] = html.unescape(raw_val)
    return result


def parse_video_str(video_str):
    """解析 Video.toString()，返回 (channelId, displayName, title) 或 None。"""
    parts = video_str.split(DELIM_VIDEO)
    # 兼容旧字段数：补齐到至少 18 个（需要到 metadataTitle）
    if len(parts) < 18:
        parts = parts + [""] * (18 - len(parts))
    channel_id = parts[IDX_CHANNEL_ID].strip()
    # 过滤 null / 非法 ID：YouTube channelId 形如 UC + 22 位 base64url
    if not channel_id or not re.fullmatch(r"UC[\w-]{20,24}", channel_id):
        return None
    # 频道名优先 secondTitle，其次 metadataTitle，最后 title
    raw_name = parts[IDX_SECOND_TITLE].strip() or parts[IDX_METADATA_TITLE].strip() or parts[IDX_TITLE].strip()
    name = _clean_channel_name(raw_name)
    title = parts[IDX_TITLE].strip()
    return channel_id, name, title


def collect_from_history(string_entries):
    """从所有 *_state_updater_data 值里提取频道，返回 {channelId: {title, sample}}。"""
    channels = {}
    for key, value in string_entries.items():
        if not key.endswith(STATE_KEY_SUFFIX):
            continue
        if not value or value.strip() == "":
            continue
        states = value.split(DELIM_STATE)
        for state in states:
            if not state:
                continue
            fields = state.split(DELIM_FIELD)
            video_str = fields[0] if fields else ""
            parsed = parse_video_str(video_str)
            if not parsed:
                continue
            cid, name, title = parsed
            entry = channels.setdefault(cid, {"title": name, "titles": []})
            # 保留出现频次最高的频道名（简单起见取第一条非空）与几个样例标题
            if not entry["title"] and name:
                entry["title"] = name
            if title and title not in entry["titles"] and len(entry["titles"]) < 3:
                entry["titles"].append(title)
    return channels


def collect_from_xmls(xml_files):
    """遍历所有 prefs XML，提取观看历史频道。"""
    channels = {}
    for name, text in xml_files:
        try:
            entries = extract_string_entries(text)
        except Exception as e:  # noqa: BLE001
            log("skip {} (parse error: {})".format(name, e))
            continue
        found = collect_from_history(entries)
        if found:
            log("{}: {} channels from history".format(name, len(found)))
        for cid, data in found.items():
            entry = channels.setdefault(cid, {"title": data["title"], "titles": []})
            if not entry["title"] and data["title"]:
                entry["title"] = data["title"]
            for t in data["titles"]:
                if t not in entry["titles"] and len(entry["titles"]) < 3:
                    entry["titles"].append(t)
    return channels


def read_history_files(zip_path):
    """读取 zip 内观看历史，返回 [(来源名, 原始值文本)]。

    两个来源：
      1) files/app_prefs/*_state_updater_data  （真实备份格式，独立文件）
      2) shared_prefs/*.xml 里的 *_state_updater_data string（老格式兜底）
    """
    values = []
    if not os.path.exists(zip_path):
        log("ERROR: zip not found: " + zip_path)
        return values
    with zipfile.ZipFile(zip_path) as zf:
        for info in zf.infolist():
            path = info.filename.replace("\\", "/")
            base = os.path.basename(path)
            # 来源1: files/app_prefs/*_state_updater_data 独立文件
            if "app_prefs" in path and base.endswith(STATE_KEY_SUFFIX) and not path.endswith("/"):
                try:
                    text = zf.read(info).decode("utf-8", "ignore")
                    if text.strip():
                        values.append((base, text))
                except Exception as e:  # noqa: BLE001
                    log("skip {} (read error: {})".format(path, e))
            # 来源2: shared_prefs/*.xml 里的 string（老格式兜底）
            elif "shared_prefs" in path and path.lower().endswith(".xml"):
                try:
                    text = zf.read(info).decode("utf-8", "ignore")
                    for key, val in extract_string_entries(text).items():
                        if key.endswith(STATE_KEY_SUFFIX) and val and val.strip():
                            values.append((base + ":" + key, val))
                except Exception as e:  # noqa: BLE001
                    log("skip {} (read error: {})".format(path, e))
    return values


def _clean_channel_name(name):
    """清洗频道名：去掉 ' • 观看数 • 时间' / '  观看数  时间' 后缀，去掉 null。

    不同 SmartTube 版本/语言的 secondTitle 格式不同：
      - "频道名 • 12万次观看 • 3天前"（点号分隔）
      - "频道名  1.6万  21小时前"（空格分隔，含普通空格/不换行空格 U+00A0）
    """
    if not name or name == "null":
        return ""
    # 点号分隔
    name = name.split("•")[0]
    # 空白分隔：用 str.split() 覆盖普通空格、U+00A0、制表符等所有空白
    parts = name.split()
    # 若首段之后跟的是"观看数/时间"样式 token，只取频道名部分
    # 常见观看数字 token: 1.6万 / 12万 / 333万 / 1.2万 / 28.9K 等；时间 token: 3天前/21小时前
    if len(parts) > 1:
        kept = [parts[0]]
        for tok in parts[1:]:
            # 数字+单位 或 时间词，视为元数据后缀，停止
            if re.match(r"^[\d.,]+\s*[万亿KkMm]?$", tok) or re.search(r"(前|今天|昨天|周|月|年|小时|分钟|秒)", tok):
                break
            kept.append(tok)
        name = " ".join(kept)
    name = name.strip()
    return "" if name == "null" else name


def collect_from_channel_groups(zip_path):
    """从 files/yt_service_prefs/*_channel_group_data 提取分类订阅频道。

    格式（ChannelGroupService）：组间 &sga;，条目间 &sgi;，条目字段间 &ci;。
    每个频道条目 = 名字 &ci; 图片URL &ci; channelId &ci; null &ci; null &ci; null &ci; -1。
    解析策略：按 &sgi; 切所有段，含 &ci; 的段取 ci[0]=名字、ci[2]=channelId。
    尽力而为，解析失败不影响主流程。
    """
    channels = {}
    if not os.path.exists(zip_path):
        return channels
    try:
        with zipfile.ZipFile(zip_path) as zf:
            for info in zf.infolist():
                path = info.filename.replace("\\", "/")
                base = os.path.basename(path)
                if "yt_service_prefs" not in path or not base.endswith("channel_group_data"):
                    continue
                text = zf.read(info).decode("utf-8", "ignore")
                found = 0
                for seg in text.split("&sgi;"):
                    if "&ci;" not in seg:
                        continue
                    fields = seg.split("&ci;")
                    # 过滤掉开头粘连的组名/%AR%/&sga; 元数据，定位 (name, channelId) 对
                    for i in range(len(fields) - 2):
                        name = _clean_channel_name(fields[i].strip())
                        cid = fields[i + 2].strip()
                        if re.fullmatch(r"UC[\w-]{20,24}", cid):
                            entry = channels.setdefault(cid, {"title": "", "titles": []})
                            if not entry["title"] and name:
                                entry["title"] = name
                            found += 1
                            break  # 一个条目只取一对，处理下一个 &sgi; 段
                log("{}: extracted {} subscribed channels".format(base, found))
    except Exception as e:  # noqa: BLE001
        log("channel_group parse skipped: {}".format(e))
    return channels


def load_existing(path):
    """加载已有 channels.json 用于增量合并。"""
    if not path or not os.path.exists(path):
        return {}
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        result = {}
        for c in data.get("channels", []):
            cid = c.get("channelId")
            if cid:
                result[cid] = {"title": c.get("title", ""), "titles": []}
        return result
    except Exception as e:  # noqa: BLE001
        log("merge file unreadable: {}".format(e))
        return {}


def write_channels(path, channels):
    out = {"channels": []}
    for cid in sorted(channels.keys()):
        data = channels[cid]
        title = _clean_channel_name(data.get("title", "")) or cid
        # description 字段供打标兜底：拼接频道名 + 样例标题
        desc_parts = [title]
        desc_parts.extend(data.get("titles", []))
        out["channels"].append({
            "channelId": cid,
            "title": title,
            "description": " | ".join(desc_parts),
        })
    with open(path, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=2)
    log("wrote {} channels -> {}".format(len(out["channels"]), path))


def main():
    ap = argparse.ArgumentParser(description="Export channel list from SmartTube backup zip")
    ap.add_argument("--zip", required=True, help="path to SmartTubeBackup.zip")
    ap.add_argument("--out", default="channels.json", help="output channels.json")
    ap.add_argument("--merge", help="existing channels.json to merge (incremental)")
    args = ap.parse_args()

    history_values = read_history_files(args.zip)
    if not history_values:
        log("no *_state_updater_data found in zip. Is this a SmartTube backup?")
        return 1

    channels = {}
    for source, value in history_values:
        states = value.split(DELIM_STATE)
        found = 0
        for state in states:
            if not state:
                continue
            fields = state.split(DELIM_FIELD)
            parsed = parse_video_str(fields[0] if fields else "")
            if not parsed:
                continue
            cid, name, title = parsed
            found += 1
            entry = channels.setdefault(cid, {"title": name, "titles": []})
            if not entry["title"] and name:
                entry["title"] = name
            if title and title not in entry["titles"] and len(entry["titles"]) < 3:
                entry["titles"].append(title)
        log("{}: {} states -> {} total channels".format(source, found, len(channels)))

    # 分类订阅频道（补充：没看过但订阅了的频道；其名字也更干净，优先采用）
    subscribed = collect_from_channel_groups(args.zip)
    added = 0
    for cid, data in subscribed.items():
        if cid not in channels:
            channels[cid] = data
            added += 1
        elif data.get("title") and channels[cid].get("title") in ("", cid):
            # 历史里是无名/脏名，用订阅里的干净名字补上
            channels[cid]["title"] = data["title"]
    if added:
        log("added {} subscribed channels not present in history".format(added))

    if args.merge:
        existing = load_existing(args.merge)
        for cid, data in existing.items():
            entry = channels.setdefault(cid, {"title": data["title"], "titles": []})
            if not entry["title"] and data["title"]:
                entry["title"] = data["title"]
        log("merged {} channels from {}".format(len(existing), args.merge))

    if not channels:
        log("no channels with channelId found in watch history.")
        return 2

    write_channels(args.out, channels)
    log("DONE. Next: python3 tag_channels.py --in {} --out channel_topics.txt".format(args.out))
    return 0


if __name__ == "__main__":
    sys.exit(main())
