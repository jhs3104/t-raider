#!/usr/bin/env bash
# 토스 주문 계열 경로 문자열을 코드에 쓰지 못하게 막는다.
# 금지 경로는 TossOrderPathGuard.kt 한 곳에만 선언하고, 테스트(src/test/)에서는 거부 검증용으로 쓸 수 있다.
source "$(dirname "$0")/_lib.sh"
read_input

case "$TOOL_NAME" in Write|Edit|MultiEdit) ;; *) exit 0 ;; esac
case "$FILE_PATH" in *.kt|*.kts|*.ts|*.tsx|*.java) ;; *) exit 0 ;; esac
case "$FILE_PATH" in
  src/test/*|*/src/test/*) exit 0 ;;
  backend/infra/src/main/kotlin/com/traid/support/toss/TossOrderPathGuard.kt|*/backend/infra/src/main/kotlin/com/traid/support/toss/TossOrderPathGuard.kt) exit 0 ;;
esac

if printf '%s' "$CONTENT" | grep -Eq '/api/v1/(orders|conditional-orders)'; then
  echo "차단: 토스 주문 경로(/api/v1/orders, /api/v1/conditional-orders)는 어떤 코드에도 쓰지 않는다. 금지 경로 선언은 support/toss/TossOrderPathGuard.kt 에만 두고, 거부 검증은 src/test/ 에서 한다." >&2
  exit 2
fi
exit 0
