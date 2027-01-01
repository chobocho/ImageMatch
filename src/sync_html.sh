#!/usr/bin/env bash
# sync_html.sh — GitHub 의 ImageMatchWeb 을 받아 build.sh 로 빌드하고, release/index.html 을 에셋으로 복사한다.
# APK 를 빌드하면 Gradle 이 저절로 부른다(app/build.gradle.kts 의 syncGame). 혼자 돌려도 된다.
#
#   ./sync_html.sh                        GitHub 의 main 을 받는다. 사본은 .imagematchweb/ 에 둔다(커밋하지 않는다)
#   IMAGEMATCH_REF=<브랜치> ./sync_html.sh   다른 브랜치나 태그를 받는다
#   IMAGEMATCH_DIR=<폴더> ./sync_html.sh     받지 않고 이 PC 의 폴더를 있는 그대로 빌드한다 (푸시하기 전에 시험할 때)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
URL="${IMAGEMATCH_URL:-https://github.com/SeunghwaCho/ImageMatchWeb.git}"
REF="${IMAGEMATCH_REF:-main}"
DST="$SCRIPT_DIR/app/src/main/assets/imagematch.html"

if [ -n "${IMAGEMATCH_DIR:-}" ]; then
  DIR="$(cd "$IMAGEMATCH_DIR" && pwd)"
else
  DIR="$SCRIPT_DIR/.imagematchweb"
  # .git 이 없으면 git 이 위의 저장소(ImageMatch)를 잡으므로 꼭 먼저 확인한다
  [ -e "$DIR/.git" ] || git init -q "$DIR"
  git -C "$DIR" fetch -q --depth 1 "$URL" "$REF"
  git -C "$DIR" checkout -q -f --detach FETCH_HEAD
fi

SRC="$DIR/release/index.html"
# 빌드가 실패했는데 옛 파일을 복사하는 일을 막으려고, 새로 만들어졌는지 시각으로 확인한다.
STAMP="$(mktemp)"; trap 'rm -f "$STAMP"' EXIT
(cd "$DIR" && bash build.sh)
[ -s "$SRC" ] && [ ! "$SRC" -ot "$STAMP" ] || { echo "[error] $SRC was not rebuilt." >&2; exit 1; }
# 앱의 뒤로 가기와 종료를 맡는 통로가 있는 게임인가 (ImageMatchWeb 1.1.0 부터)
grep -q 'imagematchBack' "$SRC" || { echo "[error] $SRC has no app bridge (imagematchBack). ImageMatchWeb 1.1.0 or later must be pushed, or build with -PwebDir=<folder>." >&2; exit 1; }

mkdir -p "$(dirname "$DST")"
cp "$SRC" "$DST"
VERSION="$(sed -n "s/^ *versionName: '\(.*\)',.*/\1/p" "$DIR/src/game/BoardProfile.ts" | tr -d '\r')"
echo "[game] ImageMatchWeb $VERSION ($(git -C "$DIR" rev-parse --short HEAD 2>/dev/null || echo '?')) -> app/src/main/assets/imagematch.html"
