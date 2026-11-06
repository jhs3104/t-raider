#!/usr/bin/env bash
# 훅 스크립트 테스트. 각 훅에 JSON 입력을 넣고 exit 코드를 확인한다.
HOOKS="$(cd "$(dirname "$0")/.." && pwd)"
PASS=0
FAIL=0

# check <이름> <기대 exit 코드> <훅 파일> <JSON>
check() {
  local name="$1" expected="$2" hook="$3" json="$4" actual
  if [ ! -f "$HOOKS/$hook" ]; then
    echo "FAIL  $name ($hook 없음)"
    FAIL=$((FAIL + 1))
    return
  fi
  printf '%s' "$json" | bash "$HOOKS/$hook" >/dev/null 2>&1
  actual=$?
  if [ "$actual" -eq "$expected" ]; then
    echo "PASS  $name"
    PASS=$((PASS + 1))
  else
    echo "FAIL  $name (기대 $expected, 실제 $actual)"
    FAIL=$((FAIL + 1))
  fi
}

# write_json <tool> <path> <content>  /  read_json <path>  /  bash_json <command>
write_json() { jq -n --arg t "$1" --arg p "$2" --arg c "$3" \
  '{tool_name:$t, tool_input:({file_path:$p} + (if $t=="Edit" then {new_string:$c} else {content:$c} end))}'; }
multi_json() { jq -n --arg p "$1" --arg c "$2" \
  '{tool_name:"MultiEdit", tool_input:{file_path:$p, edits:[{old_string:"a", new_string:"ok"},{old_string:"b", new_string:$c}]}}'; }
read_json() { jq -n --arg p "$1" '{tool_name:"Read", tool_input:{file_path:$p}}'; }
bash_json() { jq -n --arg c "$1" '{tool_name:"Bash", tool_input:{command:$c}}'; }

DOMAIN=app/src/main/kotlin/com/traid/news/command/domain/X.kt
INFRA=app/src/main/kotlin/com/traid/news/infra/X.kt

echo "== guard-domain-imports =="
H=guard-domain-imports.sh
check "domain Write: spring import 차단" 2 $H "$(write_json Write $DOMAIN $'package a\nimport org.springframework.stereotype.Service')"
check "domain Edit: spring import 차단" 2 $H "$(write_json Edit $DOMAIN 'import org.springframework.stereotype.Service')"
check "domain MultiEdit: spring import 차단" 2 $H "$(multi_json $DOMAIN 'import org.springframework.stereotype.Service')"
check "domain: jakarta.persistence 차단" 2 $H "$(write_json Write $DOMAIN 'import jakarta.persistence.Entity')"
check "domain: 다른 컨텍스트 import 차단" 2 $H "$(write_json Write $DOMAIN 'import com.traid.account.command.domain.Foo')"
check "domain: 다른 컨텍스트 query import도 차단" 2 $H "$(write_json Write $DOMAIN 'import com.traid.judgment.query.JudgmentQuery')"
check "infra: 같은 import 허용" 0 $H "$(write_json Write $INFRA $'import org.springframework.stereotype.Service\nimport jakarta.persistence.Entity\nimport com.traid.account.query.X')"
check "domain: common import 허용" 0 $H "$(write_json Write $DOMAIN 'import com.traid.common.Market')"
check "domain: 자기 컨텍스트 import 허용" 0 $H "$(write_json Write $DOMAIN 'import com.traid.news.command.domain.Article')"
check "domain: 평범한 코드 허용" 0 $H "$(write_json Write $DOMAIN 'class A')"
check "domain 아닌 .kt 허용" 0 $H "$(write_json Write app/src/main/kotlin/com/traid/news/ui/C.kt 'import org.springframework.web.bind.annotation.RestController')"
check "domain 경로여도 .kt 아니면 허용" 0 $H "$(write_json Write app/src/main/kotlin/com/traid/news/command/domain/notes.md 'import org.springframework')"
check "Read 도구는 무시" 0 $H "$(read_json $DOMAIN)"

echo "== guard-secrets =="
H=guard-secrets.sh
check "Read .env 차단" 2 $H "$(read_json /p/t-raid/.env)"
check "Read 상대 .env 차단" 2 $H "$(read_json .env)"
check "Read .env.local 차단" 2 $H "$(read_json /p/t-raid/.env.local)"
check "Read key.pem 차단" 2 $H "$(read_json /p/t-raid/certs/key.pem)"
check "Read secrets/ 차단" 2 $H "$(read_json /p/t-raid/secrets/toss.txt)"
check "Read application-local.yml 차단" 2 $H "$(read_json /p/t-raid/app/src/main/resources/application-local.yml)"
check "Read .env.example 허용" 0 $H "$(read_json /p/t-raid/.env.example)"
check "Read application-local.example.yml 허용" 0 $H "$(read_json /p/t-raid/app/src/main/resources/application-local.example.yml)"
check "Read 일반 파일 허용" 0 $H "$(read_json /p/t-raid/CLAUDE.md)"
check "Bash git push 차단" 2 $H "$(bash_json 'git push')"
check "Bash git push origin main 차단" 2 $H "$(bash_json 'git push origin main')"
check "Bash cd && git push 차단" 2 $H "$(bash_json 'cd app && git push -u origin x')"
check "Bash cat .env 차단" 2 $H "$(bash_json 'cat .env')"
check "Bash cat .env.example 허용" 0 $H "$(bash_json 'cat .env.example')"
check "Bash git status 허용" 0 $H "$(bash_json 'git status')"
check "Bash git commit 메시지에 push 단어 허용" 0 $H "$(bash_json 'git commit -m "Stop calling push"')"

echo "== guard-toss-orders =="
H=guard-toss-orders.sh
MAIN=app/src/main/kotlin/com/traid/support/toss/TossClient.kt
check "main .kt: /api/v1/orders 차단" 2 $H "$(write_json Write $MAIN 'val u = "/api/v1/orders"')"
check "main .kt: conditional-orders 차단" 2 $H "$(write_json Edit $MAIN 'val u = "/api/v1/conditional-orders/oco"')"
check "MultiEdit 차단" 2 $H "$(multi_json $MAIN 'x = "/api/v1/orders"')"
check ".ts 차단" 2 $H "$(write_json Write site/src/api.ts 'fetch("/api/v1/orders")')"
check ".kts 차단" 2 $H "$(write_json Write build.gradle.kts 'val x = "/api/v1/orders"')"
check "src/test 허용" 0 $H "$(write_json Write app/src/test/kotlin/com/traid/support/toss/GuardTest.kt 'val u = "/api/v1/orders"')"
check "TossOrderPathGuard.kt 허용" 0 $H "$(write_json Write app/src/main/kotlin/com/traid/support/toss/TossOrderPathGuard.kt 'val p = "/api/v1/orders"')"
check "다른 위치의 TossOrderPathGuard.kt는 차단" 2 $H "$(write_json Write app/src/main/kotlin/com/traid/other/TossOrderPathGuard.kt 'val p = "/api/v1/orders"')"
check "코드 파일 아님(.md) 허용" 0 $H "$(write_json Write docs/notes.md 'GET /api/v1/orders 는 쓰지 않는다')"
check "주문 경로 아닌 코드 허용" 0 $H "$(write_json Write $MAIN 'val u = "/api/v1/market-indicators/prices"')"

echo "== ktlint-after-edit =="
H=ktlint-after-edit.sh
check ".kt 편집, ktlint 있든 없든 exit 0" 0 $H "$(write_json Write /nonexistent/X.kt 'class A')"
check ".kt 아닌 파일 exit 0" 0 $H "$(write_json Write README.md 'hi')"

echo
echo "결과: PASS $PASS, FAIL $FAIL"
[ "$FAIL" -eq 0 ]
