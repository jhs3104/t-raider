# 0023. 로컬 LLM 호출을 Spring AI ChatModel로 바꾼다 (OllamaChat 한 곳에서, 재시도 없이)

## 상태

승인됨 (2026-11-30)

## 맥락

- 로컬 LLM(Ollama `qwen3:30b`)을 부르는 곳은 판정(`OllamaDecisionModel`), 차트 판정, 테마 분류, 브리핑, 에이전트(`OllamaAgentLlm`) 다섯 어댑터다. 다섯 모두 `support/ollama/OllamaChat`을 거쳐 `/api/chat`을 부른다. 지금까지 `OllamaChat`은 요청 JSON을 `Map`으로 직접 만들어 Spring `RestClient`로 보냈다.
- 요청은 모델, `stream: false`, system·user 메시지, `format`(출력 JSON Schema), `think: false`, `options.temperature: 0`, `keep_alive: 30m`이다. 모든 호출은 `LocalLlmGate`의 우선순위 줄을 지난다(ADR-0021 12절).
- 이 앱의 핵심은 "AI 판단이 맞았는지 측정했다"이다. 호출 라이브러리를 바꿔도 모델이 받는 입력이 같아야 판정 기록의 뜻이 이어진다.
- Spring AI(공식 문서·jar로 확인, 2026-11-30):
  - 2.x는 Spring Boot 4.x용이다. 이 저장소는 Boot 4.1.2, Kotlin 2.3.21이다. `2.0.3`은 Boot 4.1.x로, `2.1.0`은 Boot 4.2로 빌드됐다.
  - 모델 호출은 늘 `RetryTemplate`(Spring Framework 7의 `org.springframework.core.retry`)으로 감싼다. 기본값은 10번까지 다시 한다.
  - Boot 스타터(`spring-ai-starter-model-ollama`)는 `spring.ai.ollama.*` 설정으로 빈을 자동으로 만든다. 라이브러리(`spring-ai-ollama`)만 쓰면 직접 조립한다.
  - `OllamaChatOptions`: `format(Object)`, `disableThinking()`, `keepAlive(String)`, `temperature(Double)`.
- `engine`도 infra에 의존한다. engine은 LLM을 부르지 않는다(ADR-0005).

## 고려한 선택지

- **(가) 그대로 둔다.** 좋은 점: 바뀌는 것이 없다. 나쁜 점: 요청 JSON 모양을 직접 관리한다. 모델 공급자를 늘리거나 임베딩(ADR-0030)을 붙일 때 같은 일을 다시 한다.
- **(나) 어댑터마다 Spring AI 구현을 하나씩 더 만들고 설정으로 고른다.** 좋은 점: 설정 하나로 되돌린다. 나쁜 점: 같은 일을 하는 클래스가 쌍으로 생긴다. 다섯 어댑터로 넓히면 열 개가 되고, 지연 측정·예외 분류 코드가 둘씩 생긴다.
- **(다) `OllamaChat` 안쪽만 Spring AI `ChatModel`로 바꾼다.** 좋은 점: 다섯 어댑터와 domain·application이 바뀌지 않고 한 번에 전환된다. 나쁜 점: 설정으로 되돌릴 수 없다(되돌리기는 git으로 한다).
- **(라) Boot 스타터와 `ChatClient`를 쓴다.** 좋은 점: 코드가 짧다. 나쁜 점: 재시도 10번, 생각 모드 같은 라이브러리 기본값이 설정을 빠뜨리면 조용히 들어온다. 스타터가 infra에 있으면 engine에도 Ollama 빈이 생긴다.

## 결정

**(다)를 고른다.** (가)는 요청 모양을 계속 직접 관리한다. (나)는 같은 클래스가 쌍으로 늘고, 전환 전후 비교는 테스트로 충분하다. (라)는 기본값이 몰래 들어오고 engine에 빈이 생긴다.

1. **의존성.** `spring-ai-bom:2.0.3`과 `spring-ai-ollama`를 infra에만 넣는다. 스타터는 쓰지 않는다.
2. **조립.** `OllamaChat.client()`가 `OllamaApi`(`HttpClients.restClientBuilder`로 지금과 같은 연결 10초·읽기 시간 제한)와 `OllamaChatModel`을 직접 만든다. 스프링 빈으로 등록하지 않는다. 어댑터가 처음 쓸 때 만든다.
3. **재시도 없음.** `RetryTemplate(RetryPolicy.withMaxRetries(0))`. 한 문(`LocalLlmGate`)이 순서를 정하고, 다시 할지는 각 기능의 규칙(`max-attempts` 등)이 정한다. 라이브러리가 문 안에서 다시 하면 다른 일이 모두 밀리고 `latency_ms`가 여러 번의 합이 된다.
4. **호출마다 옵션.** 모델, `temperature(0.0)`, `keepAlive("30m")`, `disableThinking()`, `format(스키마)`. 호출은 지금처럼 `gate.call(priority) { ... }` 안에서 한다.
5. **빈 응답.** `OllamaChatModel`은 응답에 `message`가 없어도 `""`를 돌려준다. 바꾸기 전처럼 빈 내용은 "no content"로 실패시킨다.
6. **쓰지 않는 것.**
   - `ChatClient`: 아래 기능을 붙이려고 쓰는 층인데 그 기능을 쓰지 않는다.
   - 대화 메모리: 판단은 기록에 남은 입력만 보고 해야 재현된다.
   - 도구 호출: 되묻기는 코드가 정한 목록 안에서만 한다(ADR-0022).
   - 구조화 출력 변환기(`BeanOutputConverter` 등): 검증에 실패한 출력은 고치지 않고 버리고 기록한다. 변환기는 실패를 고치거나 다른 예외로 바꾼다.
   - 관측(`ObservationRegistry`): 기본 NOOP으로 둬서 프롬프트와 응답이 로그에 남지 않게 한다.
7. **바뀌지 않는 것.** 판정 모델 ID(`ollama:qwen3:30b`), 프롬프트 버전, 어댑터 다섯 개의 코드, domain·application.

## 확인 방법

- **지켜지는지:**
  - `OllamaChatTest`(MockWebServer): 요청 본문의 `model`, `messages`, `format`, `think`, `keep_alive`, `stream`이 바꾸기 전과 같다. `temperature`는 숫자로 0이다. 더 보내는 키는 `"tools": []` 하나다. 5xx 한 번에 요청은 한 번만 간다. 읽기 시간 초과는 바꾸기 전처럼 `ResourceAccessException`(원인 `HttpTimeoutException`)이다. `message`가 없는 응답은 실패한다.
  - 검토자: `llm-judgment-reviewer`(2026-11-30, 막을 위반 없음. 빈 응답 처리를 지적받아 5번으로 고쳤다).
- **맞았는지:**
  - 실제 Ollama로 최근 판정 6건을 두 방식으로 보냈다(2026-12-01). 판정과 확률은 6건 모두 같고 저장된 판정과도 같았다. 이유(`reason`) 문장은 3건이 달랐는데, 같은 프롬프트를 연달아 보내면 두 번째부터 문장이 바뀌는 Ollama의 동작 때문이었다(먼저 보낸 쪽이 늘 저장된 문장과 같았다). 같은 조건에서 두 방식의 출력은 같다.
  - 배포(2026-12-01) 뒤 7일 동안 판정·에이전트의 버린 출력 비율과 지연 p50·p95를 바꾸기 전 7일과 비교한다. 버린 출력 비율이 늘거나 p95가 20% 넘게 늘면 되돌린다(git revert).

## 결과

- 좋은 점: 다섯 어댑터와 domain·application을 바꾸지 않고 한 파일에서 전환했다. 바꾸기 전후 요청이 같다는 것을 테스트로 고정했다. ADR-0030의 임베딩(`OllamaEmbeddingModel`)이 같은 조립 방식을 쓴다.
- 대가: 의존성이 늘었다(`spring-ai-model`, `spring-ai-commons`, `spring-ai-retry`, `spring-ai-template-st`, 그리고 `spring-webflux`, `reactor-core`가 classpath에 들어온다). Spring AI 2.1(Boot 4.2)로 올릴 때 요청 모양을 다시 확인해야 한다.
- 나중에 볼 것: `OllamaAgentLlm`이 시간 초과를 `SocketTimeoutException`으로만 가려서, 바꾸기 전부터 시간 초과가 `UNREACHABLE`로 기록된다(이 결정과 별개의 기존 문제). Ollama는 temperature 0에서도 같은 프롬프트를 연달아 받으면 이유 문장이 달라질 수 있다.
