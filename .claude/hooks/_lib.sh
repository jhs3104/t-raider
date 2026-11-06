#!/usr/bin/env bash
# 훅 공통: stdin의 JSON에서 필요한 값을 꺼낸다. jq가 있으면 jq, 없으면 python3.
# 사용: source _lib.sh; read_input; $TOOL_NAME $FILE_PATH $CONTENT $COMMAND
# 파서가 없거나 입력이 올바른 JSON이 아니면 안전하게 막는다(exit 2). 이 검사는 모두 부모 셸에서 한다.

_die() { echo "훅 실패(안전을 위해 차단): $1" >&2; exit 2; }

read_input() {
  INPUT="$(cat)"
  if command -v jq >/dev/null 2>&1; then
    PARSER=jq
    printf '%s' "$INPUT" | jq -e 'type == "object"' >/dev/null 2>&1 || _die "입력이 올바른 JSON 객체가 아니다."
  elif command -v python3 >/dev/null 2>&1; then
    PARSER=python3
    printf '%s' "$INPUT" | python3 -c '
import json, sys
d = json.load(sys.stdin)
sys.exit(0 if isinstance(d, dict) else 1)
' >/dev/null 2>&1 || _die "입력이 올바른 JSON 객체가 아니다."
  else
    _die "jq와 python3 둘 다 없어 입력을 읽을 수 없다."
  fi

  TOOL_NAME="$(_field tool_name)"
  # Read·Write·Edit는 file_path, Grep은 path
  FILE_PATH="$(_field file_path)"
  COMMAND="$(_field command)"
  # Write는 content, Edit는 new_string, MultiEdit는 edits[].new_string
  CONTENT="$(_field content)"$'\n'"$(_field new_string)"$'\n'"$(_field edits_new_strings)"
}

_field() {
  if [ "$PARSER" = jq ]; then
    printf '%s' "$INPUT" | jq -r --arg f "$1" '
      .tool_input as $t
      | if $f == "tool_name" then (.tool_name // "")
        elif $f == "edits_new_strings" then ([$t.edits[]?.new_string // empty] | join("\n"))
        elif $f == "file_path" then ($t.file_path // $t.path // "")
        else ($t[$f] // "") end'
  else
    printf '%s' "$INPUT" | python3 -c '
import json, sys
f = sys.argv[1]
d = json.load(sys.stdin)
t = d.get("tool_input") or {}
if f == "tool_name":
    print(d.get("tool_name") or "")
elif f == "edits_new_strings":
    print("\n".join(e.get("new_string") or "" for e in (t.get("edits") or [])))
elif f == "file_path":
    print(t.get("file_path") or t.get("path") or "")
else:
    print(t.get(f) or "")
' "$1"
  fi
}
