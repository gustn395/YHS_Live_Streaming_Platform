// 도메인 모듈: 채팅: STOMP/WebSocket 실시간 채팅
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: JPA 공통 설정(G-D010). 메시지 도메인·저장 기반(CH-BE-01)
    implementation(project(":modules:global"))

    // 영속성 테스트: Testcontainers PostgreSQL + Flyway 마이그레이션(G-D009). streaming과 같은 묶음이다
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway")
    testRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    testRuntimeOnly("org.postgresql:postgresql")
}
