#!/usr/bin/env bash
# launchd 사용자 에이전트(app, engine)를 ~/Library/LaunchAgents 에 깔고 켠다. 다시 실행해도 안전하다.
# 환경변수 TARGET_DIR 로 plist 를 쓸 곳을 바꿀 수 있고, 바꾸면 launchctl 은 부르지 않는다(렌더링 확인용).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HERE="$ROOT/scripts/macos"
DRY=""
[ -n "${TARGET_DIR:-}" ] && DRY=1
TARGET_DIR="${TARGET_DIR:-$HOME/Library/LaunchAgents}"
UID_NUM="$(id -u)"

mkdir -p "$TARGET_DIR" "$HOME/Library/Logs/t-raider"

RUNTIME="${TRAID_RUNTIME_DIR:-$HOME/.t-raider}"

install_one() {
  local name="$1" label="com.t-raider.$1"
  # 서비스는 저장소가 아니라 deploy.sh 가 ~/.t-raider 에 둔 jar 를 띄운다(macOS가 ~/Documents 접근을 막는다).
  if [ -z "$DRY" ] && [ ! -f "$RUNTIME/$name/$name.jar" ]; then
    echo "[$name] $RUNTIME/$name/$name.jar 가 없어서 건너뜁니다. 먼저 scripts/macos/deploy.sh 를 실행하세요."
    return 0
  fi
  local plist="$TARGET_DIR/$label.plist"
  # 경로에 | 가 들어 있으면 sed 구분자와 겹치므로 거절한다.
  case "$ROOT$HOME" in *'|'*) echo "경로에 '|' 가 있으면 쓸 수 없습니다." >&2; exit 1 ;; esac
  sed -e "s|__REPO__|$ROOT|g" -e "s|__HOME__|$HOME|g" "$HERE/$label.plist.template" > "$plist"
  plutil -lint "$plist" >/dev/null
  if [ -n "$DRY" ]; then
    echo "[$name] $plist 를 만들었습니다(launchctl 호출 없음)."
    return 0
  fi
  launchctl bootout "gui/$UID_NUM/$label" 2>/dev/null || true
  launchctl bootstrap "gui/$UID_NUM" "$plist"
  launchctl enable "gui/$UID_NUM/$label"
  launchctl kickstart "gui/$UID_NUM/$label" 2>/dev/null || true
  echo "[$name] 설치하고 켰습니다: $label"
}

install_one app
install_one engine

if [ -z "$DRY" ]; then
  echo
  "$HERE/status.sh" || true
fi
