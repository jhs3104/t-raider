#!/usr/bin/env bash
# 훅 공통: stdin의 JSON에서 필요한 값을 꺼낸다. jq가 있으면 jq, 없으면 python3.
# 사용: source _lib.sh; read_input; $TOOL_NAME $FILE_PATH $CONTENT $COMMAND

read_input() {
  INPUT="$(cat)"
  TOOL_NAME="$(_field tool_name)"
  FILE_PATH="$(_field file_path)"
  COMMAND="$(_field command)"
  # Write는 content, Edit는 new_string, MultiEdit는 edits[].new_string
  CONTENT="$(_field content)"$'\n'"$(_field new_string)"$'\n'"$(_field edits_new_strings)"
}

_field() {
  if command -v jq >/dev/null 2>&1; then
    printf '%s' "$INPUT" | jq -r --arg f "$1" '
      .tool_input as $t
      | if $f == "tool_name" then (.tool_name // "")
        elif $f == "edits_new_strings" then ([$t.edits[]?.new_string // empty] | join("\n"))
        else ($t[$f] // "") end' 2>/dev/null
  elif command -v python3 >/dev/null 2>&1; then
    printf '%s' "$INPUT" | python3 -c '
import json, sys
f = sys.argv[1]
try:
    d = json.load(sys.stdin)
except Exception:
    sys.exit(0)
t = d.get("tool_input") or {}
if f == "tool_name":
    print(d.get("tool_name") or "")
elif f == "edits_new_strings":
    print("\n".join(e.get("new_string") or "" for e in (t.get("edits") or [])))
else:
    print(t.get(f) or "")
' "$1"
  else
    echo "훅 실패: jq와 python3 둘 다 없어 입력을 읽을 수 없다." >&2
    exit 2
  fi
}
