# t-raider

집 기계에서 돌아가는 개인용 주식 정보 앱이다. 국내·미국 시장 흐름과 뉴스를 모으고, AI가 뉴스마다 호재/악재를 판정한다. 국제 정세와 테마를 정리하고, 판정이 맞았는지 적중률로 측정한다. 전부 로컬에서 돌고, 2단계부터 규칙 기반 자동매매를 붙인다.

## 구조

Kotlin + Spring Boot 앱을 계층별 Gradle 모듈 넷으로 나누고, 매매 엔진(2단계) 진입점 `engine`이 다섯째다. 의존 방향은 `app`·`engine` → `infra` → `application` → `domain`이다.

- `domain/`: 순수 Kotlin. 공유 커널 `common`과 각 영역의 `command/domain`. Spring·JPA 의존성이 없다.
- `application/`: 각 영역의 `command/application`(유스케이스, 포트)과 `query`(공개 조회 인터페이스).
- `infra/`: 각 영역의 `infra`(JPA, 외부 API 어댑터, 스케줄러), 토스·KIS·HTTP 같은 기술 코드, Flyway 마이그레이션.
- `app/`: Spring Boot 진입점, REST API, `application*.yml`. `bootRun`은 여기서 띄운다.
- `engine/`: 매매 엔진 진입점(2단계, 모의 모드). app과는 DB로만 주고받는 별도 프로그램이다(ADR-0002, 0018).

각 모듈 안은 DDD 방식의 업무 영역별 패키지(`com.traid.market`, `news`, `judgment`, `insight`, `evaluation`, `account`, `trading`, 공유 커널 `common`)로 나눈다. 자세한 규칙은 `CLAUDE.md`, `docs/adr/0007-ddd-package-structure.md`, `docs/adr/0010-layered-gradle-modules.md`에 있다.

- `docs/superpowers/specs/`: 설계
- `docs/superpowers/plans/`: 구현 계획
- `docs/reference/`: 외부 API 정리
- `docs/adr/`: 설계 결정 기록
- `docs/glossary.md`: 용어집
- `.claude/`: Claude Code 작업 환경(훅, 에이전트, 스킬)

## 상태

1단계(정보)는 운영 중이다. 2단계(자동매매)는 모의 모드로만 만들었다: 엔진은 실제 주문을 보내지 않고, 토스 주문 경로는 어떤 코드에서도 부르지 않는다. 실거래는 ADR-0016의 통과 기준(판정 모델 확인 관문 포함)을 넘기 전에는 켜지 않는다. 설계는 `docs/superpowers/specs/2026-11-07-t-raid-design.md`다.

## 실행 방법

### 필요한 것

| 항목 | 용도 | 비고 |
|---|---|---|
| JDK 21 | 백엔드 | 필수 |
| Node 22 | 화면 | 필수 |
| PostgreSQL 16+ | 저장소 | `local` 프로필에만 필요. `fake`는 H2라 필요 없음 |
| Ollama | 요약·테마·국제 정세 글 | 선택. 없으면 해당 기능만 꺼진다 |
| Kev 서버 | 호재/악재 판정(무료 로컬) | 선택. 없으면 Jev나 다른 판정 모델만 쓴다 |
| Laya 서버 | 예비 판정 모델 | 선택. 기본으로는 쓰지 않는다 |

키가 비어 있으면 해당 어댑터만 꺼지고 앱은 정상 기동한다.

### 0. 먼저 키 없이 화면만 보기 (`fake` 프로필)

DB도 키도 필요 없다. H2 메모리 DB와 가짜 어댑터로 뜨고, 샘플 기사·판정이 들어 있다.

```bash
./scripts/run-fake.sh          # macOS. Windows는 .\gradlew.bat :app:bootRun --args="--spring.profiles.active=fake"
cd web && npm install && npm run dev
```

브라우저에서 http://localhost:5173 을 연다. 화면(5173)이 `/api`를 백엔드(8080)로 넘긴다.

### macOS

```bash
brew install openjdk@21 node@22 postgresql@17 ollama
brew services start postgresql@17
createdb traid
brew services start ollama      # 또는 ollama serve
ollama pull <모델 이름>
```

### Windows (4070 Super 데스크톱)

PowerShell에서 실행한다.

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
winget install OpenJS.NodeJS          # 22 이상인지 node -v 로 확인
winget install PostgreSQL.PostgreSQL.16
winget install Ollama.Ollama
```

PostgreSQL 설치 중 정한 `postgres` 비밀번호를 기억해 둔다. DB 만들기:

```powershell
& "C:\Program Files\PostgreSQL\16\bin\createdb.exe" -U postgres traid
# 또는 psql -U postgres -c "CREATE DATABASE traid;"
ollama pull <모델 이름>
```

### Ollama 모델

`ollama pull <모델 이름>`으로 받고 `ollama list`에 나온 이름을 `.env`의 `OLLAMA_MODEL`에 넣는다. 맥미니(32GB)에서는 `qwen3:30b`(30B-A3B)를 쓴다. 예비 기계인 Windows(12GB VRAM)에서는 4비트 양자화한 14B급(약 9GB)까지 들어가고, Kev(약 6.4GB)와 동시에 올리면 모자란다. 그때는 7~8B급으로 낮춘다.

### Kev / Laya (선택)

Kev는 `/v1/systemone` 형식으로 응답하는 로컬 판정 서버다. 원본 저장소의 설치 안내를 따라 설치한 뒤 띄운다.

```bash
python -m kev.serve            # Apple Silicon은 MLX, NVIDIA는 CUDA. 포트는 설정값
```

Kev를 띄운 뒤 `.env`의 `KEV_BASE_URL`에 서버 주소를 넣는다(예: `http://localhost:8091`). 띄우기 전에는 비워 둬야 판정이 연결 실패로 시간을 쓰지 않는다. Laya를 시험하려면:

```bash
pip install "laya[serve]"
laya-serve                     # 기본 포트 8000
```

그리고 `LAYA_BASE_URL=http://localhost:8000`을 넣는다. 한국어에는 다국어 체크포인트를 써야 한다. 자세한 내용은 `docs/reference/external-apis.md`.

### 실제 키로 실행 (`local` 프로필)

1. `.env.example`을 `.env`로 복사하고 키를 채운다. 각 키의 발급 위치는 파일 안 주석에 있다. `.env`는 git이 무시한다.
   - 비워 둔 키의 어댑터는 꺼진 채로 기동한다.
   - PostgreSQL 접속은 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`로 정한다.
   - 주 판정자는 `PRIMARY_MODEL`(기본 `jev`). Jev가 꺼져 있는 동안은 `kev`나 `ollama:<모델명>`을 넣는다. 고른 모델이 꺼져 있으면 jev → kev → laya → ollama 순서에서 처음 켜진 모델을 쓰고 기동 로그에 남긴다.
2. DB를 만든다: `createdb traid` (Windows는 위 안내).
3. 서버를 순서대로 띄운다: Ollama → Kev(쓸 때) → app → web.

```bash
# macOS
./scripts/run-local.sh
```

```powershell
# Windows
.\scripts\run-local.ps1
```

스크립트는 `.env`를 읽어 환경변수로 넘기고 `./gradlew :app:bootRun --args='--spring.profiles.active=local'`을 실행한다. 값은 화면에 출력하지 않는다. 처음 실행하면 Flyway가 테이블을 만든다.

화면은 다른 터미널에서:

```bash
cd web
npm install
npm run dev     # http://localhost:5173
```

`run-local.ps1`은 UTF-8(BOM 포함)이며 Windows PowerShell 5.1과 pwsh 모두에서 동작한다.

PowerShell 실행 정책 때문에 `.ps1`이 막히면 `powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1`로 실행한다.

### 지수 구성 종목 (index-members)

코스피200·나스닥100 구성 종목은 `backend/infra/src/main/resources/index-members/kospi200.csv`, `nasdaq100.csv`에 둔다. **두 파일은 헤더만 있는 빈 상태로 들어 있다.** 한 줄에 `symbol,name` 하나(예: `005930,삼성전자`, `NVDA,NVIDIA`)를 직접 채운다. 비어 있으면 보유·관심 종목 기준으로만 공시를 수집한다. 파일을 고친 뒤에는 앱을 다시 띄운다.

뉴스는 시장 전체를 한 번에 받으므로(한투 뉴스, 연합뉴스 RSS) 종목 수가 늘어도 호출 수는 그대로다. 수집 간격은 `.env`의 `COLLECTION_INTERVAL`로 정한다(ISO-8601 기간, 기본 `PT10M`):

```
COLLECTION_INTERVAL=PT30M
```

### 매매 엔진 (모의 모드)

엔진은 app과 별도 프로그램이다. app이 꺼져 있어도 돌지만 DB는 필요하다. 실제 주문은 보내지 않는다(`TRADING_MODE`는 `paper`만 받는다).

```bash
./scripts/run-engine.sh        # macOS. 저장소 .env 를 읽어 local 프로필로 엔진을 띄운다. Windows는 scripts\run-engine.ps1
./scripts/engine-stop.sh       # 비상 정지 파일(기본 ~/.t-raider/STOP)을 만든다 = 전체 정지(HALT). app이 죽어 있어도 된다
./scripts/engine-resume.sh     # 정지 파일을 지운다. 화면에서 건 DB 정지는 화면(#/trading)에서 확인 후 푼다
```

- 규칙은 `backend/infra/src/main/resources/trading-rules.yml`이고, 다른 파일은 `TRADING_RULES_FILE`로 지정한다. 순환 간격은 `ENGINE_CYCLE_DELAY`(기본 PT10S), 정지 파일 경로는 `TRADING_STOP_FILE`이다.
- 비상 정지는 두 단계다. `PAUSE_ENTRIES`는 신규 매수만 막고 청산·보호 주문은 계속 돈다. `HALT`는 보호 주문까지 모두 취소한다. 어느 쪽도 보유 종목을 자동으로 팔지 않는다. 시작할 때 보유·미체결 대사에 차이가 있으면 `HALT`로 시작한다.
- 매매 대상은 엔진이 고른다(`scope: INDEX_MEMBERS`, ADR-0018 보강 5). 코스피200·S&P500·나스닥100 구성 종목 가운데 진입 조건 판정이 있는 종목이 후보이고, 한 순환에 확률이 높은 순으로 최대 10개다. 구성 종목은 DB 계약 뷰 `trading_index_member_v`로만 읽고, 받은 지 14일이 넘거나 없으면 그 시장의 신규 진입만 멈춘다(청산은 계속). 관심 종목만 쓰려면 규칙 파일에 `scope: WATCHLIST`를 적는다. 나스닥100 구성 종목은 한투 해외 지수 마스터(`frgn_code.mst`)에서 매일 받는다(비중이 없어 히트맵은 없다). 미국 구성 종목은 S&P500 ∪ 나스닥100이고 최신성은 지수마다 따로 본다.
- 진입 경로가 둘이다(ADR-0020). 판정 경로(`entry.judgment_sma`)와 가격만 보는 돌파 경로(`entry.breakout`)이고, 같은 후보 상한·한도·주문 게이트를 쓴다. 돌파 경로는 시장마다 장이 끝난 뒤 하루 한 번 구성 종목(비중 순 시장마다 최대 100)의 일봉을 한 순환에 10개씩 나눠 훑는다. 청산 정책은 진입 경로마다 정한다(`entry.exitPolicy: FIXED`, `breakout.exitPolicy: LEVEL`). 돌파 경로로 연 종목만 지지선 손절·추적 손절·저항선 목표(`exits:`의 값)를 따르고, 판정 경로로 연 종목과 이 변경 전의 종목은 고정 손절·익절(-5%/+10%)이다. 보유 종목은 열 때 정책을 저장하고 다시 계획하지 않는다. 옛 모양(`exits.enabled`)의 규칙 파일도 읽히며 두 경로에 같은 정책으로 옮기고 경고를 한 번 남긴다. 두 경로는 규칙 파일에서 따로 끈다. 지지·저항선 계산은 공유 커널(`com.traid.common.ChartLevels`)에 있다. 백테스트에만 변형 스위치가 있다: `POST /api/trading/backtests`의 `entryPaths`(켤 진입 경로 ID 목록)와 `exitPolicy`(`FIXED` 또는 `LEVEL`, 적으면 그 실행의 모든 경로에 덮어쓴다)로 그 실행에만 규칙 사본을 바꿔 같은 실제 일봉으로 조합을 비교한다. 적지 않으면 규칙 파일대로(경로마다)이고, 운영 엔진의 규칙과 규칙 파일은 바뀌지 않는다. 모르는 ID나 빈 목록은 400이고 결과와 `note`에 쓴 경로와 방식이 남는다. 백테스트는 지수 구성 종목을 고르면 시장마다 100개(합계 200개)까지, 종목을 직접 적으면 30개까지다. 일봉 요청은 토스 공유 문 위에 초당 4건(`traid.backtest.candles-per-second`)으로 한 번 더 속도를 둬서 200종목이 약 1.5~2분 걸리고, 제한 시간은 5분이다(넘으면 503). 한 번에 하나만 돈다.
- 화면은 `#/trading`(자동매매 모의)이다. 상시 실행은 아래 "상시 실행"이 app과 같이 서비스로 돌린다.

### 검증

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew clean check   # 백엔드 (Windows는 .\gradlew.bat clean check)
cd web && npm run check                                             # 화면
```

### 상시 실행 (맥미니)

터미널을 열어 두지 않고 app(과 나중에 engine)을 서비스로 돌린다. `npm run dev`와 `run-local.sh`는 개발용이다. 서비스로 돌 때는 app이 화면까지 같이 내놓으므로 http://localhost:8080 하나만 열면 된다 (`bootJar`가 `web/dist`를 jar 안 `static/`에 넣고, 없는 화면 주소는 `index.html`로 보낸다. `/api`와 `/actuator`는 그대로이고 정적 파일도 `LocalOnlyApiFilter`를 거친다).

macOS는 백그라운드 서비스가 `~/Documents` 같은 보호 폴더를 읽지 못하게 막는다(TCC). 그래서 서비스는 저장소를 직접 쓰지 않고, `deploy.sh`가 `~/.t-raider/`에 배포한 jar와 `.env`만 쓴다.

```bash
scripts/macos/deploy.sh --env         # 처음 한 번: jar 빌드·배포 + .env 를 ~/.t-raider/.env 로 복사(권한 600)
scripts/macos/install-services.sh     # ~/Library/LaunchAgents 에 깔고 켠다. 다시 실행해도 된다
scripts/macos/status.sh               # launchctl 상태, /actuator/health, 로그 끝 20줄
scripts/macos/uninstall-services.sh   # 내리고 plist 삭제 (로그는 남김)
```

- `~/.t-raider/` 구성: `bin/run-service.sh`(실행기), `app/app.jar`, `engine/engine.jar`, `.env`(권한 600), `master.key`(토스 키 마스터 키). 폴더 권한은 700이다.
- `com.t-raider.app`·`com.t-raider.engine`은 `run-service.sh app|engine`을 부른다. 실행기는 `~/.t-raider/.env`를 읽고(값은 출력하지 않음) JDK 21로 `java -jar`를 실행한다. 빌드는 하지 않는다. jar가 아직 없는 서비스는 설치기가 건너뛴다고 알린다.
- 둘 다 `RunAtLoad`이고 비정상 종료하면 30초 뒤 다시 뜬다. 정상 종료(exit 0)는 다시 띄우지 않는다.
- 로그는 `~/Library/Logs/t-raider/`: `app.log`(Spring 로그, 10MB씩 14개까지 돌려 쓰고 전체 500MB 상한), `app.launchd.log`·`engine.launchd.log`(표준 출력·오류). 위치는 `LOG_DIR`로 바꾼다.
- **로그인할 때 시작하지, 부팅할 때 시작하지는 않는다.** 사용자 LaunchAgent이기 때문이다. 재부팅 뒤 바로 돌게 하려면 시스템 설정 > 사용자 및 그룹 > 자동 로그인을 켠다.
- PostgreSQL과 Ollama는 brew 서비스다. `brew services list`에서 `started`인지 보고, 아니면 `brew services start postgresql@17`, `brew services start ollama`.
- 업데이트: `git pull` → `scripts/macos/deploy.sh`. 빌드한 뒤 jar를 바꿔 넣고 깔려 있는 서비스를 다시 띄운다. 키를 바꿨으면 `--env`를 붙인다. `scripts/run-app.sh`는 저장소에서 직접 한 번 돌려 볼 때 쓴다(서비스를 내린 뒤).
- 화면만 고칠 때는 서비스를 그대로 두고 `cd web && npm run dev`(5173, `/api`는 8080으로 프록시). dev 서버는 하나만 띄운다.

Windows(예비 기계)는 `scripts\windows\install-services.ps1`이 작업 스케줄러에 "로그온할 때" 시작하고 실패하면 1분 뒤 재시도하는 작업을 등록한다(`-Uninstall`로 제거). app은 `run-local.ps1`(bootRun, 화면은 따로), engine은 `scripts\run-engine.ps1`을 부른다. **Windows에서는 시험하지 못한 스크립트**라 처음에는 작업 스케줄러에서 직접 확인한다.

### 주의: Windows 자동 재시작

이 앱은 PC가 켜져 있을 때만 돈다. Windows Update가 밤사이 자동으로 재시작하면 그 동안의 뉴스·공시는 놓친다. 다시 켜지면 꺼져 있던 기간을 따라잡지만, 한투 뉴스는 쪽 수 상한(20쪽)까지만, 연합뉴스 RSS는 최신 120건만 볼 수 있어 오래 꺼져 있었으면 일부가 빠질 수 있다(빠졌을 가능성이 있는 구간은 기록된다). 설정 > Windows Update > 고급 옵션에서 "활성 시간"을 정하거나 재시작 알림을 켜 두는 것을 권한다. 맥미니로 옮기면 상시 실행이 가능하다.
