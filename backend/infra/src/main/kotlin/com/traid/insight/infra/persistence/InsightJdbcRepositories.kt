package com.traid.insight.infra.persistence

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.entity.ThemeAssignment
import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.insight.command.domain.vo.ImpactDirection
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Repository
@Transactional
class ThemeAssignmentJdbc(
    private val jdbc: JdbcTemplate,
) : ThemeAssignmentRepository {
    @Transactional(readOnly = true)
    override fun classifiedIds(
        ids: Collection<UUID>,
        promptVersion: String,
    ): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        val marks = ids.joinToString(",") { "?" }
        return jdbc
            .query(
                "select article_id from theme_classification where prompt_version = ? and article_id in ($marks)",
                { rs, _ -> rs.getObject(1, UUID::class.java) },
                promptVersion,
                *ids.toTypedArray(),
            ).toSet()
    }

    override fun saveClassification(
        articleId: UUID,
        promptVersion: String,
        publishedAt: Instant,
        themeIds: List<String>,
        at: Instant,
    ) {
        jdbc.update("delete from theme_assignment where article_id = ?", articleId)
        jdbc.update("delete from theme_classification where article_id = ? and prompt_version = ?", articleId, promptVersion)
        jdbc.update(
            "insert into theme_classification (article_id, prompt_version, classified_at) values (?, ?, ?)",
            articleId,
            promptVersion,
            at.sql(),
        )
        themeIds.distinct().forEach {
            jdbc.update(
                "insert into theme_assignment (article_id, theme_id, published_at) values (?, ?, ?)",
                articleId,
                it,
                publishedAt.sql(),
            )
        }
    }

    @Transactional(readOnly = true)
    override fun assignmentsSince(since: Instant): List<ThemeAssignment> =
        jdbc.query(
            "select article_id, theme_id, published_at from theme_assignment where published_at >= ?",
            { rs, _ ->
                ThemeAssignment(rs.getObject(1, UUID::class.java), rs.getString(2), rs.instant(3))
            },
            since.sql(),
        )
}

/** 후보 기사 수는 한 문장 UPDATE로 올리고, 행이 없을 때만 INSERT한다. 동시에 겹쳐 중복 키가 나면 UPDATE를 다시 한다. */
@Repository
class ThemeCandidateJdbc(
    private val jdbc: JdbcTemplate,
) : ThemeCandidateRepository {
    override fun upsertProposed(
        name: String,
        now: Instant,
    ) {
        if (bump(name) > 0) return
        try {
            jdbc.update(
                "insert into theme_candidate (name, first_seen_at, article_count, status) values (?, ?, 1, ?)",
                name,
                now.sql(),
                ThemeCandidate.Status.PROPOSED.name,
            )
        } catch (_: DuplicateKeyException) {
            check(bump(name) > 0) { "theme candidate row vanished" }
        }
    }

    @Transactional(readOnly = true)
    override fun findByStatus(statuses: Set<ThemeCandidate.Status>): List<ThemeCandidate> =
        jdbc.query(
            "select name, first_seen_at, article_count, status from theme_candidate " +
                "where status in (${statuses.joinToString(",") { "?" }}) order by article_count desc, name",
            { rs, _ ->
                ThemeCandidate(rs.getString(1), rs.instant(2), rs.getInt(3), ThemeCandidate.Status.valueOf(rs.getString(4)))
            },
            *statuses.map { it.name }.toTypedArray(),
        )

    override fun setStatus(
        name: String,
        from: ThemeCandidate.Status,
        to: ThemeCandidate.Status,
    ): Boolean = jdbc.update("update theme_candidate set status = ? where name = ? and status = ?", to.name, name, from.name) > 0

    private fun bump(name: String) = jdbc.update("update theme_candidate set article_count = article_count + 1 where name = ?", name)
}

@Repository
class BriefingJdbc(
    private val jdbc: JdbcTemplate,
) : BriefingRepository {
    override fun save(b: GeopoliticsBriefing) {
        jdbc.update(
            "insert into geopolitics_briefing (id, category, summary, kr_impact, us_impact, source_article_ids, " +
                "generated_at, model_id, prompt_version) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            b.category.name,
            b.summary,
            b.krImpact.name,
            b.usImpact.name,
            b.sourceArticleIds.joinToString(","),
            b.generatedAt.sql(),
            b.modelId,
            b.promptVersion,
        )
    }

    @Transactional(readOnly = true)
    override fun latestPerCategory(): List<GeopoliticsBriefing> =
        jdbc
            .query(
                "select category, summary, kr_impact, us_impact, source_article_ids, generated_at, model_id, prompt_version " +
                    "from geopolitics_briefing order by generated_at desc",
            ) { rs, _ ->
                GeopoliticsBriefing(
                    category = GeopoliticsCategory.valueOf(rs.getString(1)),
                    summary = rs.getString(2),
                    krImpact = ImpactDirection.valueOf(rs.getString(3)),
                    usImpact = ImpactDirection.valueOf(rs.getString(4)),
                    sourceArticleIds =
                        rs
                            .getString(5)
                            .split(",")
                            .filter { it.isNotBlank() }
                            .map(UUID::fromString),
                    generatedAt = rs.instant(6),
                    modelId = rs.getString(7),
                    promptVersion = rs.getString(8),
                )
            }.distinctBy { it.category }
}

private fun Instant.sql(): Timestamp = Timestamp.from(this)

private fun ResultSet.instant(column: Int): Instant = getTimestamp(column).toInstant()
