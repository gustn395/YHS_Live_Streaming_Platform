// 도메인 모듈: 댓글: 방송·영상 댓글
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: JPA 공통 설정·BaseTimeEntity(G-D010)
    implementation(project(":modules:global"))
    // 다른 모듈 공개 계약만 쓴다: 방송 상태 조회(`broadcast.app.api`, BC-D056)·회원 닉네임 조회(`member.app.api`, MB-D029).
    // 경계는 app ModuleBoundaryTest가 검사한다
    implementation(project(":modules:broadcast"))
    implementation(project(":modules:member"))
    // REST Spec(Swagger) 어노테이션(G-D008). broadcast·streaming·chat과 같다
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
