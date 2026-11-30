package com.traid.insight.infra.config

import com.traid.insight.command.application.ApproveThemeCandidateUseCase
import com.traid.insight.command.application.BriefingWriter
import com.traid.insight.command.application.ClassifyThemesUseCase
import com.traid.insight.command.application.ThemeBoardUseCase
import com.traid.insight.command.application.ThemeCatalog
import com.traid.insight.command.application.ThemeClassifier
import com.traid.insight.command.application.WriteBriefingsUseCase
import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.infra.client.OllamaBriefingWriter
import com.traid.insight.infra.client.OllamaThemeClassifier
import com.traid.insight.infra.fake.FakeBriefingWriter
import com.traid.insight.infra.fake.FakeThemeClassifier
import com.traid.insight.infra.file.ThemeCatalogLoader
import com.traid.judgment.query.JudgmentQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.time.Clock

@Configuration
class InsightConfig {
    @Bean
    @Profile("!fake")
    fun themeClassifier(
        props: TraidProperties,
        gate: LocalLlmGate,
    ): ThemeClassifier = OllamaThemeClassifier(props.ollama.baseUrl, props.ollama.model, gate = gate)

    @Bean
    @Profile("fake")
    fun fakeThemeClassifier(): ThemeClassifier = FakeThemeClassifier()

    @Bean
    @Profile("!fake")
    fun briefingWriter(
        props: TraidProperties,
        clock: Clock,
        gate: LocalLlmGate,
    ): BriefingWriter = OllamaBriefingWriter(props.ollama.baseUrl, props.ollama.model, clock, gate = gate)

    @Bean
    @Profile("fake")
    fun fakeBriefingWriter(clock: Clock): BriefingWriter = FakeBriefingWriter(clock)

    @Bean
    fun themeCatalog(candidates: ThemeCandidateRepository) = ThemeCatalog(ThemeCatalogLoader.load(), candidates)

    @Bean
    fun classifyThemesService(
        articles: ArticleQuery,
        classifier: ThemeClassifier,
        catalog: ThemeCatalog,
        assignments: ThemeAssignmentRepository,
        candidates: ThemeCandidateRepository,
        clock: Clock,
    ) = ClassifyThemesUseCase(articles, classifier, catalog, assignments, candidates, clock)

    @Bean
    fun writeBriefingsService(
        articles: ArticleQuery,
        writer: BriefingWriter,
        briefings: BriefingRepository,
        clock: Clock,
    ) = WriteBriefingsUseCase(articles, writer, briefings, clock)

    @Bean
    fun approveThemeCandidateService(candidates: ThemeCandidateRepository) = ApproveThemeCandidateUseCase(candidates)

    @Bean
    fun themeBoardService(
        catalog: ThemeCatalog,
        assignments: ThemeAssignmentRepository,
        articles: ArticleQuery,
        judgments: JudgmentQuery,
        clock: Clock,
    ) = ThemeBoardUseCase(catalog, assignments, articles, judgments, clock)
}
