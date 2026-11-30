package com.traid

import com.traid.news.query.EmbeddingClusteringOffReasonView
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.support.BlankExternalKeys
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@SpringBootTest
@BlankExternalKeys
@ActiveProfiles("fake")
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class FakeProfileTest {
    @Autowired
    lateinit var dataSource: DataSource

    @Autowired
    lateinit var embeddingClustering: EmbeddingClusteringQuery

    @Test
    fun fakeProfileRunsOnH2WithoutPostgres() {
        dataSource.connection.use { assertTrue(it.metaData.url.startsWith("jdbc:h2:mem:")) }
    }

    /** ADR-0030 5절: H2에는 pgvector가 없어 cluster-v2는 늘 꺼진다. */
    @Test
    fun clusterV2IsAlwaysOffInTheFakeProfile() {
        assertEquals(EmbeddingClusteringOffReasonView.FAKE_PROFILE, embeddingClustering.status().offReason)
    }
}
