// 각 컨텍스트의 command.application(유스케이스, 포트)과 query(공개 조회 인터페이스). Spring·JPA를 쓰지 않는다.
plugins {
    `java-test-fixtures`
}

dependencies {
    api(project(":domain"))
    implementation("org.slf4j:slf4j-api")

    testImplementation("io.mockk:mockk:1.14.5")
}
