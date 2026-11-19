rootProject.name = "t-raider"

// 계층별 모듈. 의존 방향: app → infra → application → domain (ADR-0010)
include("domain", "application", "infra", "app", "engine")
