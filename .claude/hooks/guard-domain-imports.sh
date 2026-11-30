#!/usr/bin/env bash
# command/domain 의 .kt 파일과 domain 모듈(common 포함)의 .kt 파일이 Spring, JPA, 다른 컨텍스트를 import하지 못하게 막는다.
# domain 모듈은 Gradle 의존성으로도 막혀 있다. 이 훅은 편집하는 순간에 먼저 알려 준다.
source "$(dirname "$0")/_lib.sh"
read_input

case "$TOOL_NAME" in Write|Edit|MultiEdit) ;; *) exit 0 ;; esac
case "$FILE_PATH" in *.kt) ;; *) exit 0 ;; esac
case "$FILE_PATH" in */command/domain/*|backend/domain/src/*|*/backend/domain/src/*) ;; *) exit 0 ;; esac

# 파일 경로에서 자기 컨텍스트를 꺼낸다: .../com/traid/<ctx>/command/domain/...
OWN="$(printf '%s' "$FILE_PATH" | sed -n 's#.*/com/traid/\([a-z0-9_]*\)/command/domain/.*#\1#p')"
IMPORTS="$(printf '%s\n' "$CONTENT" | grep -E '^[[:space:]]*import[[:space:]]' || true)"
[ -z "$IMPORTS" ] && exit 0

if printf '%s\n' "$IMPORTS" | grep -Eq 'import[[:space:]]+(org\.springframework|jakarta\.persistence)\.'; then
  echo "차단: domain 모듈과 command/domain 에서 org.springframework, jakarta.persistence 를 import할 수 없다. 도메인은 순수 Kotlin으로 두고 JPA 엔티티는 infra에 둔다." >&2
  exit 2
fi

while IFS= read -r ctx; do
  [ -z "$ctx" ] && continue
  if [ "$ctx" != "common" ] && [ "$ctx" != "$OWN" ]; then
    echo "차단: command/domain 에서 다른 컨텍스트(com.traid.$ctx)를 import할 수 없다. 컨텍스트 사이는 application 계층에서 query 인터페이스나 도메인 이벤트로 연결한다." >&2
    exit 2
  fi
done < <(printf '%s\n' "$IMPORTS" | sed -n 's#.*import[[:space:]]\{1,\}com\.traid\.\([A-Za-z0-9_]*\)\..*#\1#p')

exit 0
