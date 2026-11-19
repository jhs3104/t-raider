# t-raider

집 기계에서 돌아가는 개인용 주식 정보 앱이다. 국내·미국 시장 흐름과 뉴스를 모으고, AI가 뉴스마다 호재/악재를 판정한다. 국제 정세와 테마를 정리하고, 판정이 맞았는지 적중률로 측정한다. 전부 로컬에서 돌고, 2단계부터 규칙 기반 자동매매를 붙인다.

## 구조

Kotlin + Spring Boot 앱 하나를 계층별 Gradle 모듈 네 개로 나눈다. 의존 방향은 `app → infra → application → domain`이다.

- `domain/`: 순수 Kotlin. 공유 커널 `common`과 각 영역의 `command/domain`. Spring·JPA 의존성이 없다.
- `application/`: 각 영역의 `command/application`(유스케이스, 포트)과 `query`(공개 조회 인터페이스).
- `infra/`: 각 영역의 `infra`(JPA, 외부 API 어댑터, 스케줄러), 토스·KIS·HTTP 같은 기술 코드, Flyway 마이그레이션.
- `app/`: Spring Boot 진입점, REST API, `application*.yml`. `bootRun`은 여기서 띄운다.

각 모듈 안은 DDD 방식의 업무 영역별 패키지(`com.traid.market`, `news`, `judgment`, `insight`, `evaluation`, `account`, 공유 커널 `common`)로 나눈다. 자세한 규칙은 `CLAUDE.md`, `docs/adr/0007-ddd-package-structure.md`, `docs/adr/0010-layered-gradle-modules.md`에 있다.

- `docs/superpowers/specs/`: 설계
- `docs/superpowers/plans/`: 구현 계획
- `docs/reference/`: 외부 API 정리
- `docs/adr/`: 설계 결정 기록
- `docs/glossary.md`: 용어집
- `.claude/`: Claude Code 작업 환경(훅, 에이전트, 스킬)

## 상태

1단계(정보) 구현 완료, 사용자 확인 대기. 주문 기능은 없다. 진행 내용은 `docs/superpowers/plans/2026-11-07-phase1-morning-report.md`에 있다.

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
brew install openjdk@21 node@22 postgresql@16 ollama
brew services start postgresql@16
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

`ollama pull <모델 이름>`으로 받고 `ollama list`에 나온 이름을 `.env`의 `OLLAMA_MODEL`에 넣는다. 4비트 양자화한 14B급 모델(약 9GB)이 12GB VRAM에 들어간다. 다만 Kev(약 6.4GB)와 12GB에서 동시에 올리면 모자란다. 둘을 번갈아 돌리거나 Ollama 모델을 7~8B급으로 낮춘다. 맥미니(24GB)로 옮기면 둘 다 올라간다.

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

### 종목 목록 (universe)

코스피200·나스닥100 구성 종목은 `infra/src/main/resources/universe/kospi200.csv`, `nasdaq100.csv`에 둔다. **두 파일은 헤더만 있는 빈 상태로 들어 있다.** 한 줄에 `symbol,name` 하나(예: `005930,삼성전자`, `NVDA,NVIDIA`)를 직접 채운다. 비어 있으면 보유·관심 종목 기준으로만 공시를 수집한다. 파일을 고친 뒤에는 앱을 다시 띄운다.

뉴스는 시장 전체를 한 번에 받으므로(한투 뉴스, 연합뉴스 RSS) 종목 수가 늘어도 호출 수는 그대로다. 수집 간격은 `.env`의 `COLLECTION_INTERVAL`로 정한다(ISO-8601 기간, 기본 `PT10M`):

```
COLLECTION_INTERVAL=PT30M
```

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

Windows(예비 기계)는 `scripts\windows\install-services.ps1`이 작업 스케줄러에 "로그온할 때" 시작하고 실패하면 1분 뒤 재시도하는 작업을 등록한다(`-Uninstall`로 제거). 지금은 `run-local.ps1`(bootRun, 화면은 따로)만 부르고, `scripts\run-engine.ps1`이 없으면 engine은 건너뛴다. **Windows에서는 시험하지 못한 스크립트**라 처음에는 작업 스케줄러에서 직접 확인한다.

### 주의: Windows 자동 재시작

이 앱은 PC가 켜져 있을 때만 돈다. Windows Update가 밤사이 자동으로 재시작하면 그 동안의 뉴스·공시는 놓친다. 다시 켜지면 꺼져 있던 기간을 따라잡지만, 한투 뉴스는 쪽 수 상한(20쪽)까지만, 연합뉴스 RSS는 최신 120건만 볼 수 있어 오래 꺼져 있었으면 일부가 빠질 수 있다(빠졌을 가능성이 있는 구간은 기록된다). 설정 > Windows Update > 고급 옵션에서 "활성 시간"을 정하거나 재시작 알림을 켜 두는 것을 권한다. 맥미니로 옮기면 상시 실행이 가능하다.
