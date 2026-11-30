#!/usr/bin/env bash
# 저장소에서 빌드한 jar 와 실행기를 ~/.t-raider 로 배포하고, 깔려 있는 서비스를 다시 띄운다.
# launchd 서비스는 ~/Documents 를 읽지 못하므로(macOS TCC) 서비스가 쓰는 파일은 모두 여기로 옮긴다.
#
#   scripts/macos/deploy.sh            jar 빌드·복사 + 실행기 복사 + 서비스 재시작
#   scripts/macos/deploy.sh --env      위에 더해 저장소의 .env 를 ~/.t-raider/.env 로 복사(권한 600)
#
# .env 는 키가 바뀌었을 때만 --env 로 다시 복사한다. 값은 출력하지 않는다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
RUNTIME="${TRAID_RUNTIME_DIR:-$HOME/.t-raider}"
UID_NUM="$(id -u)"
COPY_ENV=""
[ "${1:-}" = "--env" ] && COPY_ENV=1

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [ -x /usr/libexec/java_home ] && JH="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
  export JAVA_HOME="$JH"
fi

mkdir -p "$RUNTIME/bin" "$RUNTIME/app" "$RUNTIME/engine" "$HOME/Library/Logs/t-raider"
chmod 700 "$RUNTIME"

cd "$ROOT"
if [ ! -d web/node_modules ]; then
  (cd web && npm ci)
fi

TASKS=(":app:bootJar")
HAS_ENGINE=""
if [ -f backend/engine/build.gradle.kts ]; then
  TASKS+=(":engine:bootJar")
  HAS_ENGINE=1
fi
./gradlew --console=plain "${TASKS[@]}"

pick_jar() { ls -t "$1"/build/libs/*.jar 2>/dev/null | grep -v -- '-plain' | head -n 1; }

# 실행 중인 jar 를 덮어쓰지 않도록 임시 파일에 복사한 뒤 바꿔 넣는다.
install_jar() {
  local src="$1" dst="$2"
  cp "$src" "$dst.tmp"
  mv -f "$dst.tmp" "$dst"
  echo "배포: $dst"
}

install_jar "$(pick_jar backend/app)" "$RUNTIME/app/app.jar"
if [ -n "$HAS_ENGINE" ]; then
  install_jar "$(pick_jar backend/engine)" "$RUNTIME/engine/engine.jar"
fi

cp "$ROOT/scripts/macos/runtime/run-service.sh" "$RUNTIME/bin/run-service.sh"
chmod 755 "$RUNTIME/bin/run-service.sh"

if [ -n "$COPY_ENV" ]; then
  if [ ! -f "$ROOT/.env" ]; then
    echo "저장소에 .env 가 없습니다." >&2
    exit 1
  fi
  umask 077
  cp "$ROOT/.env" "$RUNTIME/.env.tmp"
  chmod 600 "$RUNTIME/.env.tmp"
  mv -f "$RUNTIME/.env.tmp" "$RUNTIME/.env"
  echo "배포: $RUNTIME/.env (권한 600, 값은 출력하지 않음)"
elif [ ! -f "$RUNTIME/.env" ]; then
  echo "주의: $RUNTIME/.env 가 없습니다. 처음 한 번은 'scripts/macos/deploy.sh --env' 로 실행하세요."
fi

# 이미 깔린 서비스만 다시 띄운다. 처음 설치는 install-services.sh 가 한다.
for name in app engine; do
  label="com.t-raider.$name"
  if launchctl print "gui/$UID_NUM/$label" >/dev/null 2>&1; then
    launchctl kickstart -k "gui/$UID_NUM/$label" >/dev/null 2>&1 || true
    echo "재시작: $label"
  fi
done
