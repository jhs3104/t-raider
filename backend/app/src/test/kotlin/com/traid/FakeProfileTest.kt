package com.traid

import com.traid.support.BlankExternalKeys
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import javax.sql.DataSource
import kotlin.test.assertTrue

@SpringBootTest
@BlankExternalKeys
@ActiveProfiles("fake")
class FakeProfileTest {
    @Autowired
    lateinit var dataSource: DataSource

    @Test
    fun fakeProfileRunsOnH2WithoutPostgres() {
        dataSource.connection.use { assertTrue(it.metaData.url.startsWith("jdbc:h2:mem:")) }
    }
}
