#!/usr/bin/env bash
# 상시 실행용. 필요하면 화면과 jar를 빌드하고 local 프로필로 앱 jar를 띄운다 (launchd가 이 스크립트를 부른다).
# .env 는 run-local.sh 와 같은 방식으로 읽고 값은 출력하지 않는다. 로그는 $LOG_DIR(기본 ~/Library/Logs/t-raider)/app.log 로 돌린다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [ -x /usr/libexec/java_home ] && JH="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
  export JAVA_HOME="$JH"
fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"

ENV_FILE="$ROOT/.env"
if [ ! -f "$ENV_FILE" ]; then
  echo ".env 파일이 없습니다. .env.example 을 .env 로 복사하고 값을 채우세요." >&2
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

LOG_DIR="${LOG_DIR:-$HOME/Library/Logs/t-raider}"
mkdir -p "$LOG_DIR"

# 화면 의존성이 없으면 설치한다. Gradle의 bootJar가 npm run build 를 부르고 web/dist 를 jar에 넣는다.
if [ ! -d web/node_modules ]; then
  (cd web && npm ci)
fi
./gradlew --console=plain :app:bootJar

JAR="$(ls -t backend/app/build/libs/*.jar | grep -v -- '-plain' | head -n 1)"
echo "실행: $JAR (로그: $LOG_DIR/app.log)"
exec "$JAVA_BIN" -jar "$JAR" \
  --spring.profiles.active=local \
  --logging.file.name="$LOG_DIR/app.log" \
  --logging.logback.rollingpolicy.max-file-size=10MB \
  --logging.logback.rollingpolicy.max-history=14 \
  --logging.logback.rollingpolicy.total-size-cap=500MB
