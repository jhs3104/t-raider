#!/usr/bin/env bash
# 편집한 .kt 파일을 ktlint CLI로 포맷한다. ktlint가 PATH에 없으면 아무것도 하지 않는다.
# Gradle은 편집마다 돌리기에 느리므로 쓰지 않는다. 검사는 ./gradlew check 가 맡는다.
source "$(dirname "$0")/_lib.sh"
read_input

case "$FILE_PATH" in *.kt) ;; *) exit 0 ;; esac
[ -f "$FILE_PATH" ] || exit 0
command -v ktlint >/dev/null 2>&1 || exit 0

ktlint --format "$FILE_PATH" >/dev/null 2>&1 || true
exit 0
