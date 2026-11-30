rootProject.name = "t-raider"

// 계층별 모듈. 의존 방향: app → infra → application → domain (ADR-0010)
// 모듈 폴더는 backend/ 아래에 있다. Gradle 프로젝트 이름(:domain, :app 등)은 폴더와 상관없이 그대로다.
listOf("domain", "application", "infra", "app", "engine").forEach {
    include(it)
    project(":$it").projectDir = file("backend/$it")
}
