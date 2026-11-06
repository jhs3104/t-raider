#!/usr/bin/env bash
# 비밀값 파일 읽기와 git push를 막는다.
source "$(dirname "$0")/_lib.sh"
read_input

deny() { echo "차단: $1" >&2; exit 2; }

case "$TOOL_NAME" in
  Read)
    base="$(basename "$FILE_PATH")"
    case "$base" in
      .env.example) ;;
      .env|.env.*|*.env) deny "$base 는 읽지 않는다. 변수 이름은 .env.example 에 있다." ;;
      *.pem) deny "$base 는 읽지 않는다." ;;
      application-local.yml|application-local.yaml) deny "$base 는 읽지 않는다. 형식은 application-local.example.yml 을 본다." ;;
    esac
    case "/$FILE_PATH" in
      */secrets/*) deny "secrets/ 아래 파일은 읽지 않는다." ;;
    esac
    ;;
  Bash)
    if printf '%s' "$COMMAND" | grep -Eq '(^|[;&|(`[:space:]])git[[:space:]]+push([[:space:]]|$)'; then
      deny "git push 는 하지 않는다. 원격 반영은 사용자가 직접 한다."
    fi
    stripped="$(printf '%s' "$COMMAND" | sed 's/\.env\.example//g')"
    if printf '%s' "$stripped" | grep -Eq '(^|[[:space:]/="'"'"'])\.env($|[^A-Za-z0-9_])|\.pem($|[[:space:]"'"'"';|&])|(^|[[:space:]/="'"'"'])secrets/|application-local\.ya?ml'; then
      deny "비밀값 파일(.env, *.pem, secrets/, application-local.yml)은 명령으로도 읽지 않는다."
    fi
    ;;
esac
exit 0
