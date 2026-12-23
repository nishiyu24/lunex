#!/usr/bin/env bash
# Lunex が使う Enderframe（MOD と、内包するエンジン Bulix）の置き場所 .enderframe/repo を Maven の形で作る（PI-1。
# DESIGN_PLAN.md B §8.8）。Enderframe はまだどこにも公開されていないので、gradle.properties の enderframe_commit の
# ソースを書き出してビルドする。手元のチェックアウトの未コミットの変更は使わず、そのフォルダーにも書き込まない。
#
#   bash scripts/enderframe-repo.sh            # なければ作る（同じコミットのものがあれば何もしない）
#   bash scripts/enderframe-repo.sh --force    # 作り直す
#
#   ENDERFRAME_SOURCE  ソースの取得先（git のフォルダーか URL）。既定は ../EnderFrameLib、なければ GitHub
#   BULIX_SOURCE       エンジンの取得先（Enderframe の scripts/engine-repo.sh がそのまま読む）。既定は GitHub の公開物
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
URL="https://github.com/nishiyu24/EnderFrameLib.git"
OUT="$ROOT/.enderframe"

property() { sed -n "s/^$1=//p" "$ROOT/gradle.properties" | tr -d '\r'; }
commit="$(property enderframe_commit)"
version="$(property enderframe_version)"
bulix="$(property bulix_version)"
[ -n "$commit" ] && [ -n "$version" ] && [ -n "$bulix" ] || { echo "[enderframe-repo] gradle.properties に enderframe_commit・enderframe_version・bulix_version が無い" >&2; exit 2; }

stamp="$commit $version $bulix"
if [ "${1:-}" != --force ] && [ -f "$OUT/stamp" ] && [ "$(cat "$OUT/stamp")" = "$stamp" ]; then
  echo "[enderframe-repo] $OUT/repo は $commit のもの"; exit 0
fi

source="${ENDERFRAME_SOURCE:-}"
if [ -z "$source" ]; then
  source="$URL"
  if git -C "$ROOT/../EnderFrameLib" cat-file -e "$commit^{commit}" 2>/dev/null; then source="$ROOT/../EnderFrameLib"; fi
fi

tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
echo "[enderframe-repo] $source の $commit をビルドする"
git clone --quiet --no-checkout "$source" "$tmp/src"
git -C "$tmp/src" -c advice.detachedHead=false checkout --quiet "$commit"
# 固定したエンジンの版が、Enderframe のコミットが固定している版と同じか
locked="$(bash "$tmp/src/scripts/engine-repo.sh" --version)"
[ "$locked" = "$bulix" ] || { echo "[enderframe-repo] bulix_version=$bulix だが、$commit が固定しているのは $locked" >&2; exit 2; }
(cd "$tmp/src" && bash scripts/engine-repo.sh build/engine-repo && bash ./gradlew --no-daemon --console=plain -q publish)

mkdir -p "$tmp/repo"
cp -R "$tmp/src/build/repo/." "$tmp/repo/"
cp -R "$tmp/src/build/engine-repo/io" "$tmp/repo/"
jar="$tmp/repo/com/nishiyu/enderframelib/enderframelib/$version/enderframelib-$version.jar"
[ -f "$jar" ] || { echo "[enderframe-repo] $version の JAR ができていない" >&2; exit 1; }
rm -rf -- "$OUT/repo" "$OUT/stamp"
mkdir -p "$OUT"
mv "$tmp/repo" "$OUT/repo"
printf '%s' "$stamp" > "$OUT/stamp"
echo "[enderframe-repo] $OUT/repo を作った（$(sha256sum "$OUT/repo/${jar#"$tmp/repo/"}" | cut -c1-16)…）"
