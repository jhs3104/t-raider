#!/usr/bin/env bash
# 서비스 상태, 헬스, 로그 끝 20줄. 환경변수나 설정 값은 찍지 않는다.
set -uo pipefail

UID_NUM="$(id -u)"
LOG_DIR="${LOG_DIR:-$HOME/Library/Logs/t-raider}"

for name in app engine; do
  label="com.t-raider.$name"
  echo "== $label =="
  if out="$(launchctl print "gui/$UID_NUM/$label" 2>/dev/null)"; then
    # state, pid, 마지막 종료 코드, 실행 횟수만 뽑는다 (environment 블록은 건드리지 않는다)
    echo "$out" | grep -E '^\s*(state|pid|runs|last exit code|program) =' | sed 's/^\s*/  /'
  else
    echo "  로드돼 있지 않습니다."
  fi
done

echo
echo "== 헬스 (http://127.0.0.1:8080/actuator/health) =="
curl -s -m 5 -H 'Host: localhost:8080' http://127.0.0.1:8080/actuator/health || echo "응답 없음"
echo

for f in app.log app.launchd.log engine.launchd.log; do
  if [ -f "$LOG_DIR/$f" ]; then
    echo
    echo "== $LOG_DIR/$f (끝 20줄) =="
    tail -n 20 "$LOG_DIR/$f"
  fi
done
