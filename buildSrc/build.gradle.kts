// 루트 빌드의 evalCheck·evalReport가 쓰는 검사기(ADR-0036). 앱 모듈과는 상관없다.
plugins {
    `embedded-kotlin`
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(gradleApi())
    implementation("org.yaml:snakeyaml:2.6")
    testImplementation(kotlin("test"))
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// Gradle 8부터 buildSrc의 테스트는 저절로 돌지 않는다. buildSrc를 만들 때마다 검사기의 테스트도 돌려서,
// 실패하면 ./gradlew 실행 전체가 실패한다. 루트 작업은 buildSrc의 작업에 의존할 수 없어서 finalizedBy로 건다.
tasks.named("jar") {
    finalizedBy("test")
}
