// 도메인 모듈: 방송: 방송 생성·수정·조회, 방송 상태 관리
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: JPA 공통 설정·BaseTimeEntity·Clock(G-D001, G-D010, BC-D010)
    implementation(project(":modules:global"))
    // 회원 공개 계약 member.app.api(닉네임 일괄 조회·활성 회원 여부, BC-D007·BC-D011). BC-W01 완료 기준으로 먼저 연결한다
    implementation(project(":modules:member"))
    // REST Spec 애너테이션(ApiV1BroadcastSpec, G-D008). member와 같은 방식이다
    implementation(libs.springdoc.openapi.starter.webmvc.ui)

    // 영속성 테스트: Testcontainers PostgreSQL + Flyway 마이그레이션(G-D009)
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway")
    testRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    testRuntimeOnly("org.postgresql:postgresql")
}
