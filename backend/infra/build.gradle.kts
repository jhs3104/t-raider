// 각 컨텍스트의 infra(JPA, 외부 API 어댑터, 스케줄러)와 com.traid.support의 기술 코드, Flyway 마이그레이션.
plugins {
    kotlin("plugin.spring")
    kotlin("plugin.jpa")
}

dependencies {
    api(project(":application"))
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    // RestClient(spring-web)
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.yaml:snakeyaml")
    runtimeOnly("org.postgresql:postgresql")
    // fake 프로필: PostgreSQL 없이 화면을 볼 때 쓰는 메모리 DB
    runtimeOnly("com.h2database:h2")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation(testFixtures(project(":application")))
    testImplementation("io.mockk:mockk:1.14.5")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    // Spring AI
    implementation(platform("org.springframework.ai:spring-ai-bom:2.0.3"))
    implementation("org.springframework.ai:spring-ai-ollama")
    // 사건 묶기 cluster-v2 (ADR-0030). 스타터·자동 설정 없이 PgVectorStore만 쓴다.
    implementation("org.springframework.ai:spring-ai-pgvector-store")

    // pgvector가 든 PostgreSQL로 마이그레이션과 PgVectorStore를 확인한다. Docker가 없으면 건너뛴다.
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}
