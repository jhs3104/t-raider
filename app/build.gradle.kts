// Spring Boot 진입점과 REST API(com.traid.support.web), application*.yml. bootRun·bootJar는 이 모듈에만 있다.
plugins {
    kotlin("plugin.spring")
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":infra"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")

    testImplementation(testFixtures(project(":application")))
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("io.mockk:mockk:1.14.5")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
    testImplementation("io.zonky.test:embedded-postgres:2.1.1")
    testImplementation(platform("io.zonky.test.postgres:embedded-postgres-binaries-bom:17.5.0"))
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-windows-amd64")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-amd64")
}
