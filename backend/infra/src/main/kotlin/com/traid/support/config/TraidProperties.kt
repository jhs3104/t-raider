package com.traid.support.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal
import java.time.Duration

/** 키가 비어 있으면 그 어댑터는 꺼진 채로 앱이 뜬다. 값은 환경변수로만 들어온다. */
@ConfigurationProperties("traid")
data class TraidProperties(
    val toss: Toss = Toss(),
    val secrets: Secrets = Secrets(),
    val yonhap: Yonhap = Yonhap(),
    val dart: Dart = Dart(),
    val sec: Sec = Sec(),
    val fred: Fred = Fred(),
    val kis: Kis = Kis(),
    val upbit: Upbit = Upbit(),
    val judgment: Judgment = Judgment(),
    val ollama: Ollama = Ollama(),
    val collection: Collection = Collection(),
    val evaluation: Evaluation = Evaluation(),
    val agent: Agent = Agent(),
    val news: News = News(),
) {
    data class Toss(
        val clientId: String = "",
        val clientSecret: String = "",
        val baseUrl: String = "https://openapi.tossinvest.com",
    ) {
        val enabled: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

        override fun toString() = "Toss(clientId=${mask(clientId)}, clientSecret=${mask(clientSecret)}, baseUrl=$baseUrl)"
    }

    /** 마스터 키 파일은 저장소에 올리지 않는다. */
    data class Secrets(
        val masterKeyFile: String =
            java.nio.file.Path
                .of(System.getProperty("user.home"), ".t-raider", "master.key")
                .toString(),
    )

    data class Yonhap(
        val enabled: Boolean = true,
        val urls: List<String> = listOf("https://www.yna.co.kr/rss/economy.xml", "https://www.yna.co.kr/rss/market.xml"),
    )

    data class Dart(
        val apiKey: String = "",
        val baseUrl: String = "https://opendart.fss.or.kr",
    ) {
        val enabled: Boolean get() = apiKey.isNotBlank()

        override fun toString() = "Dart(apiKey=${mask(apiKey)}, baseUrl=$baseUrl)"
    }

    data class Sec(
        val userAgent: String = "",
        val dataBaseUrl: String = "https://data.sec.gov",
        val wwwBaseUrl: String = "https://www.sec.gov",
    ) {
        val enabled: Boolean get() = userAgent.isNotBlank()
    }

    data class Fred(
        val apiKey: String = "",
        val baseUrl: String = "https://api.stlouisfed.org",
    ) {
        val enabled: Boolean get() = apiKey.isNotBlank()

        override fun toString() = "Fred(apiKey=${mask(apiKey)}, baseUrl=$baseUrl)"
    }

    data class Kis(
        val appKey: String = "",
        val appSecret: String = "",
        val restBaseUrl: String = "https://openapi.koreainvestment.com:9443",
        val wsUrl: String = "ws://ops.koreainvestment.com:21000",
        val masterUrl: String = "https://new.real.download.dws.co.kr/common/master/fo_idx_code_mts.mst.zip",
        val kospiMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/kospi_code.mst.zip",
        val overseasIndexMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/frgn_code.mst.zip",
        val kosdaqMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/kosdaq_code.mst.zip",
        val nasdaqMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/nasmst.cod.zip",
        val nyseMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/nysmst.cod.zip",
        val amexMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/amsmst.cod.zip",
        val nightFuturesCode: String = "",
        val codes: Codes = Codes(),
        /** 한투 초당 건수 제한(EGW00201)을 피한다. */
        val minRequestInterval: Duration = Duration.ofMillis(250),
        val rateLimitBackoff: Duration = Duration.ofSeconds(1),
    ) {
        val enabled: Boolean get() = appKey.isNotBlank() && appSecret.isNotBlank()

        override fun toString() =
            "Kis(appKey=${mask(appKey)}, appSecret=${mask(appSecret)}, restBaseUrl=$restBaseUrl, wsUrl=$wsUrl, " +
                "masterUrl=$masterUrl, nightFuturesCode=$nightFuturesCode)"
    }

    data class KisItem(
        val code: String,
        val marketDiv: String = "N",
    )

    data class Codes(
        val nasdaq: KisItem = KisItem("COMP"),
        val sp500: KisItem = KisItem("SPX"),
        val nasdaq100: KisItem = KisItem("NDX"),
        val sox: KisItem = KisItem("SOX"),
        val vix: KisItem = KisItem("VIX"),
        val wti: KisItem = KisItem("WTIF", "S"),
        val gold: KisItem = KisItem("NYGOLD", "S"),
        val us10y: KisItem = KisItem("Y0202", "I"),
    )

    data class Upbit(
        val baseUrl: String = "https://api.upbit.com",
        val enabled: Boolean = true,
    )

    data class Ollama(
        val baseUrl: String = "",
        val model: String = "",
    ) {
        val enabled: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()
    }

    data class Judgment(
        val threshold: BigDecimal = BigDecimal("0.6"),
        val lateAfter: Duration = Duration.ofHours(6),
        val primaryModel: String = "jev",
        val models: Map<String, ModelProps> = emptyMap(),
        val lookback: Duration = Duration.ofDays(7),
    )

    data class ModelProps(
        val baseUrl: String = "",
        val apiKey: String = "",
        val type: String = "systemone",
        val monthlyCallLimit: Int = 50000,
        val threshold: BigDecimal? = null,
        /** 호스팅 Jev는 "jev-latest" 같은 model 이름을 요구한다. 비우면 보내지 않는다. */
        val model: String = "",
    ) {
        override fun toString() =
            "ModelProps(baseUrl=$baseUrl, apiKey=${mask(apiKey)}, type=$type, model=$model, " +
                "monthlyCallLimit=$monthlyCallLimit, threshold=$threshold)"
    }

    data class News(
        val clustering: NewsClustering = NewsClustering(),
    )

    /** ADR-0030. Ollama 주소는 traid.ollama.base-url을 같이 쓴다. 비밀값이 아니라 환경변수를 따로 두지 않는다. */
    data class NewsClustering(
        val embeddingModel: String = com.traid.news.command.domain.service.EmbeddingClusterPolicyService.EMBEDDING_MODEL,
    )

    data class Collection(
        val interval: Duration = Duration.ofMinutes(10),
    )

    data class Evaluation(
        val lookback: Duration = Duration.ofDays(30),
        /** ADR-0019 판정 모델 확인 관문. */
        val modelCheckTargetPerMarket: Int = 100,
    )

    data class Agent(
        val disclosure: AgentDisclosure = AgentDisclosure(),
        val mood: AgentMood = AgentMood(),
        val opinion: AgentOpinion = AgentOpinion(),
        val deliberation: AgentDeliberation = AgentDeliberation(),
        val team: AgentTeam = AgentTeam(),
    )

    /**
     * 팀 회의(ADR-0037). 코드 기본값은 꺼짐이고 출고 설정(application.yml)은 켠다(ADR-0037 변경 2026-12-06, 켜기).
     * 엔진은 규칙 파일의 team.enabled가 켜졌을 때 결정을 읽는다. 예산은 라운드·시간·도구 요청 실행 수이고 LLM 호출 수 상한은 없다(ADR-0040).
     */
    data class AgentTeam(
        val enabled: Boolean = false,
        val poolSize: Int = 10,
        val maxRounds: Int = 6,
        val maxDuration: Duration = Duration.ofMinutes(20),
        val maxToolRequests: Int = 30,
        val event: AgentTeamEvent = AgentTeamEvent(),
    )

    /** 사건 회의(ADR-0038). 기본값은 ADR-0038 2·3절의 숫자다. 팀 회의(enabled)가 켜져 있을 때만 돈다. */
    data class AgentTeamEvent(
        val enabled: Boolean = true,
        val maxPerDay: Int = 6,
        val minGap: Duration = Duration.ofMinutes(20),
        val symbolCooldown: Duration = Duration.ofHours(2),
        val maxAge: Duration = Duration.ofHours(1),
        val lookback: Duration = Duration.ofHours(2),
        val maxRounds: Int = 4,
        val maxDuration: Duration = Duration.ofMinutes(12),
        val maxToolRequests: Int = 15,
        val newsMinProbability: BigDecimal = BigDecimal("0.8"),
        val priceMove: BigDecimal = BigDecimal("0.05"),
        val indexMove: BigDecimal = BigDecimal("0.02"),
    )

    /** ADR-0022 1단계(그림자)에서는 엔진이 협의 결과를 쓰지 않는다. */
    data class AgentDeliberation(
        val enabled: Boolean = true,
        val maxPerCycle: Int = 3,
    )

    data class AgentDisclosure(
        val threshold: BigDecimal = BigDecimal("0.6"),
    )

    data class AgentMood(
        val threshold: BigDecimal = BigDecimal("0.6"),
        val krAt: java.time.LocalTime = java.time.LocalTime.of(8, 30),
        val usBeforeOpen: Duration = Duration.ofMinutes(60),
        val llmDeadlineBeforeOpen: Duration = Duration.ofMinutes(10),
    )

    data class AgentOpinion(
        val threshold: BigDecimal = BigDecimal("0.6"),
        val scanInterval: Duration = Duration.ofMinutes(1),
        val maxPerCycle: Int = 5,
        val maxQueue: Int = 200,
        val maxAttempts: Int = 2,
        val symbolCooldown: Duration = Duration.ofHours(2),
        val lateAfter: Duration = Duration.ofHours(6),
    )
}

/** 비밀값이 로그·toString에 나오지 않게 가린다. */
private fun mask(secret: String) = if (secret.isBlank()) "" else "***"
