# engine-stop.sh와 engine-resume.sh가 source해서 쓴다. 정지 파일 경로를 엔진과 같은 방식으로 정한다.
# 순서: ~/.t-raider/.env (서비스가 읽는 파일), 저장소 .env (개발 실행이 읽는 파일)의 TRADING_STOP_FILE, 둘 다 비면 ~/.t-raider/STOP.
# 셸에 내보낸 환경변수는 보지 않는다(서비스로 도는 엔진은 그 값을 모르기 때문이다). 앞의 ~ 는 홈으로 바꾼다(엔진도 같다).
resolve_stop_file() {
  local root candidate line value=""
  root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
  for candidate in "$HOME/.t-raider/.env" "$root/.env"; do
    [ -f "$candidate" ] || continue
    line="$(grep -E '^TRADING_STOP_FILE=' "$candidate" | tail -1 | cut -d= -f2- | tr -d '\r' || true)"
    line="${line%\"}"; line="${line#\"}"; line="${line%\'}"; line="${line#\'}"
    if [ -n "$line" ]; then value="$line"; break; fi
  done
  if [ -z "$value" ]; then value="$HOME/.t-raider/STOP"; fi
  case "$value" in
    "~") value="$HOME" ;;
    "~/"*) value="$HOME/${value#\~/}" ;;
  esac
  printf '%s' "$value"
}
