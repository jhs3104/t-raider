#!/usr/bin/env bash
# launchd 에이전트를 내리고 plist 를 지운다. 로그 파일은 남긴다.
set -euo pipefail

UID_NUM="$(id -u)"
for name in app engine; do
  label="com.t-raider.$name"
  plist="$HOME/Library/LaunchAgents/$label.plist"
  launchctl bootout "gui/$UID_NUM/$label" 2>/dev/null || true
  if [ -f "$plist" ]; then
    rm -f "$plist"
    echo "[$name] 내리고 plist 를 지웠습니다."
  else
    echo "[$name] 설치돼 있지 않습니다."
  fi
done
