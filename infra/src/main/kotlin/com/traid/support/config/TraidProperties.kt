package com.traid.support.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal
import java.time.Duration

/**
 * 외부 키와 설정. 키가 비어 있으면 해당 출처의 enabled가 false이고 어댑터는 꺼진 채로 앱이 기동한다.
 * 값은 환경변수로만 들어온다 (application.yml 참고).
 */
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
) {
    data class Toss(
        val clientId: String = "",
        val clientSecret: String = "",
        val baseUrl: String = "https://openapi.tossinvest.com",
    ) {
        val enabled: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

        override fun toString() = "Toss(clientId=${mask(clientId)}, clientSecret=${mask(clientSecret)}, baseUrl=$baseUrl)"
    }

    /** 암호화한 값(토스 키)을 푸는 마스터 키 파일. 파일 내용은 무작위 32바이트이고 저장소에 올리지 않는다. */
    data class Secrets(
        val masterKeyFile: String =
            java.nio.file.Path
                .of(System.getProperty("user.home"), ".t-raider", "master.key")
                .toString(),
    )

    /** 연합뉴스 경제·마켓 RSS. 키가 필요 없어 기본으로 켜져 있고 테스트에서는 끈다. */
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

    /** 한국투자증권. 코스피200 야간선물 실시간 체결용. nightFuturesCode가 비면 마스터에서 최근월을 고른다. */
    data class Kis(
        val appKey: String = "",
        val appSecret: String = "",
        val restBaseUrl: String = "https://openapi.koreainvestment.com:9443",
        val wsUrl: String = "ws://ops.koreainvestment.com:21000",
        val masterUrl: String = "https://new.real.download.dws.co.kr/common/master/fo_idx_code_mts.mst.zip",
        /** 상장 종목 마스터. 키 없이 받는다. */
        val kospiMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/kospi_code.mst.zip",
        /** 해외 지수 구성 마스터(나스닥100·다우30·S&P500 편입 표시). 키 없이 받는다. 매일 갱신된다. */
        val overseasIndexMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/frgn_code.mst.zip",
        val kosdaqMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/kosdaq_code.mst.zip",
        val nasdaqMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/nasmst.cod.zip",
        val nyseMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/nysmst.cod.zip",
        val amexMasterUrl: String = "https://new.real.download.dws.co.kr/common/master/amsmst.cod.zip",
        val nightFuturesCode: String = "",
        val codes: Codes = Codes(),
        /** REST 요청 사이 최소 간격. 초당 건수 제한(EGW00201)을 피한다. */
        val minRequestInterval: Duration = Duration.ofMillis(250),
        /** 초당 건수 제한에 걸렸을 때 다시 보내기 전에 쉬는 시간. */
        val rateLimitBackoff: Duration = Duration.ofSeconds(1),
    ) {
        val enabled: Boolean get() = appKey.isNotBlank() && appSecret.isNotBlank()

        override fun toString() =
            "Kis(appKey=${mask(appKey)}, appSecret=${mask(appSecret)}, restBaseUrl=$restBaseUrl, wsUrl=$wsUrl, " +
                "masterUrl=$masterUrl, nightFuturesCode=$nightFuturesCode)"
    }

    /** 한투 해외지수·원자재·금리 종목 코드와 시장 구분 코드. 실제 형식이 다르면 설정만 바꾼다. */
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

    /** 키가 필요 없는 공개 시세. 기본으로 켜져 있고 테스트에서는 끈다. */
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

    /** type은 "systemone" 또는 "ollama". baseUrl이 비면 그 모델은 꺼진 상태다. */
    data class ModelProps(
        val baseUrl: String = "",
        val apiKey: String = "",
        val type: String = "systemone",
        val monthlyCallLimit: Int = 50000,
        val threshold: BigDecimal? = null,
        /** System One 요청의 model 필드. 호스팅 Jev는 "jev-latest" 같은 이름을 요구한다. 비우면 보내지 않는다. */
        val model: String = "",
    ) {
        override fun toString() =
            "ModelProps(baseUrl=$baseUrl, apiKey=${mask(apiKey)}, type=$type, model=$model, " +
                "monthlyCallLimit=$monthlyCallLimit, threshold=$threshold)"
    }

    data class Collection(
        val interval: Duration = Duration.ofMinutes(10),
    )

    data class Evaluation(
        val lookback: Duration = Duration.ofDays(30),
        /** 판정 모델 확인 관문(ADR-0019): 시장마다 정답을 붙일 목표 건수. */
        val modelCheckTargetPerMarket: Int = 100,
    )

    /** 에이전트 팀 (ADR-0021 8절). 기본값은 application.yml에도 적는다. */
    data class Agent(
        val disclosure: AgentDisclosure = AgentDisclosure(),
        val mood: AgentMood = AgentMood(),
        val opinion: AgentOpinion = AgentOpinion(),
        val deliberation: AgentDeliberation = AgentDeliberation(),
    )

    /** 협의 (ADR-0022). 1단계(그림자)에서는 한 번짜리 의견과 따로 돌고 엔진은 쓰지 않는다. */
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

/** 비밀값은 로그·toString에 나오지 않게 비어 있지 않으면 ***로 가린다. */
private fun mask(secret: String) = if (secret.isBlank()) "" else "***"
