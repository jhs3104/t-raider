#!/usr/bin/env bash
# 비상 정지 파일을 지운다. DB의 정지 상태(화면에서 건 것, 시작할 때 대사 차이로 건 것)는 따로 풀어야 한다.
# 전체 정지(HALT)에서 풀리면 엔진은 첫 순환에서 빠진 보호 주문부터 다시 건다.
set -euo pipefail

# shellcheck source=scripts/stop-file.sh
source "$(dirname "${BASH_SOURCE[0]}")/stop-file.sh"
STOP_FILE="$(resolve_stop_file)"
if [ -e "$STOP_FILE" ]; then
  rm -f "$STOP_FILE"
  echo "RESUMED: stop file removed ($STOP_FILE)"
else
  echo "RUNNING: no stop file ($STOP_FILE)"
fi
echo "화면의 비상 정지가 켜져 있으면 엔진은 계속 정지 상태입니다(DB 상태는 화면에서 해제)."
