// 매매 엔진 진입점(2단계, 모의 모드). 별도 프로그램이고 app과는 DB로만 주고받는다 (ADR-0002, 0018).
// trading 컨텍스트와 그것이 쓰는 기술 코드(설정, 데이터 소스, 토스 클라이언트, Flyway)만 올린다. 수집기, 판정기, 스케줄러, 웹 서버는 올리지 않는다.
plugins {
    kotlin("plugin.spring")
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":infra"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")

    testImplementation(testFixtures(project(":application")))
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("io.mockk:mockk:1.14.5")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
}
