#!/usr/bin/env bash
# 비상 정지 파일을 만든다. 파일이 있으면 매매 엔진은 전체 정지(HALT)다: 보호 주문까지 모두 취소하고 아무 주문도 내지 않는다.
# app이나 DB가 죽어 있어도 쓸 수 있다. 자동으로 팔지 않는다. 풀려면 scripts/engine-resume.sh.
set -euo pipefail

# shellcheck source=scripts/stop-file.sh
source "$(dirname "${BASH_SOURCE[0]}")/stop-file.sh"
STOP_FILE="$(resolve_stop_file)"
mkdir -p "$(dirname "$STOP_FILE")"
touch "$STOP_FILE"
echo "STOPPED (HALT): $STOP_FILE"
echo "엔진은 다음 순환(기본 10초 안)에 모든 미체결 주문을 취소하고 멈춥니다. 보유 종목은 그대로 둡니다."
