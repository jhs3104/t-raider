#!/usr/bin/env bash
# 저장소 루트의 .env 를 읽어 환경변수로 넘기고 local 프로필로 매매 엔진(모의 모드)을 띄운다.
# 값은 출력하지 않는다. 빈 값은 건너뛰어서 어댑터가 꺼진 상태로 기동한다.
# 엔진은 app과 별도 프로그램이다. app이 떠 있지 않아도 돈다(DB가 필요하다).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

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
  # 변수 이름 형식이 아니면 건너뛴다
  if ! [[ "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
    continue
  fi
  # 값을 감싼 따옴표 한 겹을 벗긴다
  if [[ "$value" =~ ^\"(.*)\"$ ]] || [[ "$value" =~ ^\'(.*)\'$ ]]; then
    value="${BASH_REMATCH[1]}"
  fi
  if [ -n "$value" ]; then
    export "$key=$value"
    loaded=$((loaded + 1))
  fi
done < "$ENV_FILE"

echo ".env 에서 값이 있는 변수 ${loaded}개를 불러왔습니다 (값은 출력하지 않음)."
exec ./gradlew :engine:bootRun --args='--spring.profiles.active=local'
