#!/usr/bin/env bash
# Freshtube 一键发布脚本
# 流程：校验 → 编译(JDK17 串行离线) → 建 Release → 上传 APK（不上传 zip）
# 用法：
#   export GH_TOKEN=ghp_xxx                      # token 只在环境变量，不落盘
#   ./tools/freshtube-release.sh                 # 自动从 build.gradle 读版本号
#   ./tools/freshtube-release.sh 34.12-fq        # 或显式指定版本
#   DRY_RUN=1 ./tools/freshtube-release.sh       # 只打印流程，不执行
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# ---------- 可配置项 ----------
OWNER="${FRESHTUBE_OWNER:-liujiuliang-prog}"
REPO="${FRESHTUBE_REPO:-SmartTube-JL}"
BRANCH="${FRESHTUBE_BRANCH:-feature/ai-topic-tagging-p1}"
FLAVOR_TASK="${FRESHTUBE_TASK:-:smarttubetv:assembleStstableDebug}"
JDK17="${JAVA_HOME:-/root/.sdkman/candidates/java/current}"
DRY_RUN="${DRY_RUN:-0}"

run() {
  if [[ "$DRY_RUN" == "1" ]]; then
    printf '[DRY-RUN] %s\n' "$*"
  else
    "$@"
  fi
}

die() { echo "ERROR: $*" >&2; exit 1; }

# ---------- 1. 前置校验 ----------
echo "==> [1/5] 前置校验"
[[ -f gradlew ]] || die "未在仓库根目录（找不到 gradlew）"
[[ -d "$JDK17/bin" ]] || die "JDK17 路径无效: $JDK17（可设 JAVA_HOME）"
[[ -n "${GH_TOKEN:-}" ]] || [[ "$DRY_RUN" == "1" ]] || die "请先 export GH_TOKEN=ghp_xxx"
export JAVA_HOME="$JDK17"
export PATH="$JAVA_HOME/bin:$PATH"

# 版本号：参数优先，否则从 build.gradle 读
if [[ $# -ge 1 && -n "$1" ]]; then
  VERSION="$1"
else
  VERSION="$(grep -m1 'versionName' smarttubetv/build.gradle | sed -E 's/.*versionName[[:space:]]+"([^"]+)".*/\1/')"
fi
[[ -n "$VERSION" ]] || die "读取版本号失败"
TAG="v${VERSION}"
echo "    版本: $VERSION / tag: $TAG / 分支: $BRANCH"

# ---------- 2. 编译 ----------
echo "==> [2/5] 编译 $FLAVOR_TASK (JDK17, 串行, 离线)"
run ./gradlew "$FLAVOR_TASK" --no-parallel --max-workers=1 --offline

# ---------- 3. 定位 APK 并校验 ----------
echo "==> [3/5] 定位 APK"
APK="smarttubetv/build/outputs/apk/ststable/debug/SmartTube_stable_${VERSION}_universal.apk"
if [[ "$DRY_RUN" != "1" ]]; then
  [[ -f "$APK" ]] || APK="$(find smarttubetv/build/outputs/apk -name '*ststable*universal*.apk' | head -1)"
  [[ -f "$APK" ]] || die "找不到编译产物 APK"
  echo "    APK: $APK ($(du -h "$APK" | cut -f1))"
  # 隐私校验：安装包内不应含真实订阅频道 ID
  UC_COUNT=$(unzip -p "$APK" raw/channel_topics.txt 2>/dev/null | grep -c '^UC' || true)
  echo "    真实频道ID数量: $UC_COUNT (应为 0)"
fi

# ---------- 4. 创建 Release ----------
echo "==> [4/5] 创建 Release $TAG"
API="https://api.github.com/repos/$OWNER/$REPO/releases"
TAG_URL="$API/tags/$TAG"
RELEASE_ID=""
if [[ "$DRY_RUN" != "1" ]]; then
  RELEASE_ID=$(curl -s -H "Authorization: token $GH_TOKEN" "$TAG_URL" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('id',''))" 2>/dev/null || true)
  if [[ -z "$RELEASE_ID" ]]; then
    BODY="Freshtube $VERSION — 独立包名 com.freshqueue.tv，可并存。源码构建，无账号信息。详见修改清单。"
    PAYLOAD=$(python3 -c "import json,sys; print(json.dumps({'tag_name':sys.argv[1],'name':'Freshtube '+sys.argv[2],'body':sys.argv[3],'draft':False,'prerelease':False,'target_commitish':sys.argv[4]}))" "$TAG" "$VERSION" "$BODY" "$BRANCH")
    RELEASE_ID=$(curl -s -H "Authorization: token $GH_TOKEN" -X POST "$API" -d "$PAYLOAD" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('id',''))")
  fi
  [[ -n "$RELEASE_ID" ]] || die "创建 Release 失败"
  echo "    Release id: $RELEASE_ID"
fi

# ---------- 5. 上传 APK（仅 APK，不上传 zip）----------
echo "==> [5/5] 上传 APK"
if [[ "$DRY_RUN" == "1" ]]; then
  run curl -s -H "Authorization: token \$GH_TOKEN" -X POST \
    "https://uploads.github.com/repos/$OWNER/$REPO/releases/<id>/assets?name=Freshtube_ststable_${VERSION}_universal.apk" \
    --data-binary "@$APK"
else
  UPLOAD_URL="https://uploads.github.com/repos/$OWNER/$REPO/releases/$RELEASE_ID/assets"
  ASSET_NAME="Freshtube_ststable_${VERSION}_universal.apk"
  # 若同名 asset 已存在先删除，保证可重跑
  EXISTING=$(curl -s -H "Authorization: token $GH_TOKEN" "$API/$RELEASE_ID/assets" | python3 -c "
import sys,json
d=json.load(sys.stdin)
print(' '.join(str(a['id']) for a in d if a['name']=='$ASSET_NAME'))
" 2>/dev/null || true)
  for aid in $EXISTING; do
    curl -s -o /dev/null -H "Authorization: token $GH_TOKEN" -X DELETE "https://api.github.com/repos/$OWNER/$REPO/releases/assets/$aid"
  done
  HTTP=$(curl -s -o /tmp/freshtube_upload_resp.json -w "%{http_code}" \
    -H "Authorization: token $GH_TOKEN" \
    -H "Content-Type: application/vnd.android.package-archive" \
    -X POST "$UPLOAD_URL?name=$ASSET_NAME" --data-binary "@$APK")
  [[ "$HTTP" == "201" ]] || die "上传失败 HTTP $HTTP: $(cat /tmp/freshtube_upload_resp.json)"
  DL=$(python3 -c "import json; print(json.load(open('/tmp/freshtube_upload_resp.json')).get('browser_download_url',''))")
  echo "    完成: $DL"
fi

echo "==> 发布完成: https://github.com/$OWNER/$REPO/releases/tag/$TAG"
