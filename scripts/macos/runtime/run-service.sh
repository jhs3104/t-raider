#!/usr/bin/env bash
# launchd가 부르는 실행기. deploy.sh 가 ~/.t-raider/bin/ 에 복사한다.
# macOS는 백그라운드 서비스가 ~/Documents 같은 보호 폴더를 읽지 못하게 막으므로(TCC),
# 서비스는 저장소가 아니라 ~/.t-raider 에 배포된 jar 와 .env 만 쓴다.
# 사용: run-service.sh app|engine
set -euo pipefail

NAME="${1:?app 또는 engine}"
case "$NAME" in app|engine) ;; *) echo "알 수 없는 서비스: $NAME" >&2; exit 2 ;; esac

RUNTIME="${TRAID_RUNTIME_DIR:-$HOME/.t-raider}"
cd "$RUNTIME"

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [ -x /usr/libexec/java_home ] && JH="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
  export JAVA_HOME="$JH"
fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"

ENV_FILE="$RUNTIME/.env"
if [ ! -f "$ENV_FILE" ]; then
  echo "$ENV_FILE 가 없습니다. 저장소에서 scripts/macos/deploy.sh 를 실행하세요." >&2
  exit 1
fi

loaded=0
while IFS= read -r line || [ -n "$line" ]; do
  line="${line%$'\r'}"
  case "$line" in
    ''|\#*) continue ;;
  esac
  key="${line%%=*}"
  value="${line#*=}"
  if ! [[ "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
    continue
  fi
  if [[ "$value" =~ ^\"(.*)\"$ ]] || [[ "$value" =~ ^\'(.*)\'$ ]]; then
    value="${BASH_REMATCH[1]}"
  fi
  if [ -n "$value" ]; then
    export "$key=$value"
    loaded=$((loaded + 1))
  fi
done < "$ENV_FILE"
echo ".env 에서 값이 있는 변수 ${loaded}개를 불러왔습니다 (값은 출력하지 않음)."

JAR="$RUNTIME/$NAME/$NAME.jar"
if [ ! -f "$JAR" ]; then
  echo "$JAR 가 없습니다. 저장소에서 scripts/macos/deploy.sh 를 실행하세요." >&2
  exit 1
fi

LOG_DIR="${LOG_DIR:-$HOME/Library/Logs/t-raider}"
mkdir -p "$LOG_DIR"
echo "실행: $JAR (로그: $LOG_DIR/$NAME.log)"
exec "$JAVA_BIN" -jar "$JAR" \
  --spring.profiles.active=local \
  --logging.file.name="$LOG_DIR/$NAME.log" \
  --logging.logback.rollingpolicy.max-file-size=10MB \
  --logging.logback.rollingpolicy.max-history=14 \
  --logging.logback.rollingpolicy.total-size-cap=500MB
