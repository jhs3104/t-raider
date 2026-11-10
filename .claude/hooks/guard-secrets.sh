#!/usr/bin/env bash
# 비밀값 파일 읽기와 강제 push를 막는다. 일반 push는 허용한다.
# Read/Grep: 경로가 비밀값 파일이면 차단.
# Bash: 강제 push(--force, -f, --force-with-lease, +refspec), 그리고 비밀값 파일을 읽거나 복사하거나 내보내는 명령만 차단한다. 단순 언급은 막지 않는다.
source "$(dirname "$0")/_lib.sh"
read_input

deny() { echo "차단: $1" >&2; exit 2; }

check_path() {
  local p="$1" base
  base="$(basename "$p")"
  case "$base" in
    .env.example) ;;
    .env|.env.*|*.env) deny "$base 는 읽지 않는다. 변수 이름은 .env.example 에 있다." ;;
    *.pem) deny "$base 는 읽지 않는다." ;;
    application-local.yml|application-local.yaml) deny "$base 는 읽지 않는다. 형식은 application-local.example.yml 을 본다." ;;
  esac
  case "/$p" in
    */secrets|*/secrets/*) deny "secrets/ 아래 파일은 읽지 않는다." ;;
  esac
}

SECRET_RE='(^|[[:space:]/=<])\.env([^A-Za-z0-9_]|$)|\.pem([^A-Za-z0-9_]|$)|(^|[[:space:]/=<])secrets/|application-local\.ya?ml'
READERS='cat|less|more|head|tail|grep|egrep|fgrep|rg|ag|sed|awk|cut|sort|strings|xxd|od|base64|source|\.|cp|mv|scp|rsync|curl|wget|tar|zip|bat|nl|tac|diff|cmp|uniq|openssl'

check_segment() {
  local seg="$1" w first="" stripped
  seg="$(printf '%s' "$seg" | tr -d "\"'")"
  # 앞쪽 VAR=값, sudo, command, env 는 건너뛰고 첫 명령어를 찾는다
  for w in $seg; do
    case "$w" in
      *=*|sudo|command|env|exec|time|nohup) continue ;;
    esac
    first="$w"
    break
  done
  [ -z "$first" ] && return 0
  first="${first##*/}"

  # cp/mv: 마지막 인자가 비밀값 파일이고 앞의 원본이 모두 example 파일이면 허용(예시에서 만들기)
  if [ "$first" = cp ] || [ "$first" = mv ]; then
    local args=() seen=0 last_secret=0 all_example=1 a n
    for a in $seg; do
      if [ $seen -eq 0 ]; then
        case "${a##*/}" in cp|mv) seen=1 ;; esac
        continue
      fi
      case "$a" in -*) continue ;; esac
      args+=("$a")
    done
    n=${#args[@]}
    if [ "$n" -ge 2 ]; then
      if printf '%s' "${args[$((n - 1))]}" | grep -Eq "$SECRET_RE"; then last_secret=1; fi
      for ((i = 0; i < n - 1; i++)); do
        case "${args[$i]}" in *example*) ;; *) all_example=0 ;; esac
      done
      if [ $last_secret -eq 1 ] && [ $all_example -eq 1 ]; then return 0; fi
    fi
  fi

  stripped="$(printf '%s' "$seg" | sed 's/\.env\.example//g')"
  printf '%s' "$stripped" | grep -Eq "$SECRET_RE" || return 0

  if printf '%s' "$first" | grep -Eq "^($READERS)\$"; then
    deny "비밀값 파일(.env, *.pem, secrets/, application-local.yml)은 명령으로도 읽거나 복사하지 않는다."
  fi
  if printf '%s' "$stripped" | grep -Eq '<[[:space:]]*[^[:space:]]*'; then
    # 입력 리디렉션(< .env)으로 읽는 경우
    if printf '%s' "$stripped" | grep -Eq "<[[:space:]]*[^[:space:]]*($SECRET_RE|\.env([^A-Za-z0-9_]|\$))"; then
      deny "비밀값 파일은 리디렉션으로도 읽지 않는다."
    fi
  fi
  return 0
}

case "$TOOL_NAME" in
  Read|Grep)
    [ -n "$FILE_PATH" ] && check_path "$FILE_PATH"
    ;;
  Bash)
    # 따옴표 안의 글(커밋 메시지 등)은 git push 판단에서 뺀다. 일반 push는 허용하고 강제 push만 막는다.
    noquote="$(printf '%s' "$COMMAND" | sed -e 's/"[^"]*"//g' -e "s/'[^']*'//g")"
    pushcmd="$(printf '%s' "$noquote" | grep -Eo '(^|[;&|(`[:space:]])git([[:space:]]+(-C[[:space:]]+[^[:space:]]+|-c[[:space:]]+[^[:space:]]+|--[A-Za-z-]+(=[^[:space:]]+)?|-[A-Za-z]))*[[:space:]]+push([[:space:]][^;&|]*)?' || true)"
    if [ -n "$pushcmd" ] && printf '%s' "$pushcmd" | grep -Eq '[[:space:]](--force(-with-lease|-if-includes)?(=[^[:space:]]*)?|-[A-Za-z]*f[A-Za-z]*|\+[^[:space:]]+)([[:space:]]|$)'; then
      deny "강제 push는 하지 않는다. 원격 이력을 덮어쓰지 않는다."
    fi
    # 명령을 ; && || | 개행 $( ( 백틱 기준으로 나눠서 조각마다 검사
    while IFS= read -r seg || [ -n "$seg" ]; do
      [ -z "$seg" ] && continue
      check_segment "$seg"
    done < <(printf '%s' "$COMMAND" | sed -e 's/&&/;/g' -e 's/||/;/g' | tr ';|(`' '\n\n\n\n')
    ;;
esac
exit 0
