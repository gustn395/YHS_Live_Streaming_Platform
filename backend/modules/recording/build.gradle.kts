// 도메인 모듈: 녹화: 방송 녹화, 녹화 파일 저장(S3)·조회
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: JPA 공통 설정·BaseTimeEntity·Clock·보안(G-D001, G-D010)
    implementation(project(":modules:global"))
    // broadcast 공개 계약(`broadcast.app.api`)만 쓴다: 방송 매핑·상태 조회와 방송 이벤트(RC-D015 (3)). 경계는 app ModuleBoundaryTest가 검사한다
    implementation(project(":modules:broadcast"))
    // Hook 수신 컨트롤러를 API 문서에서 숨기는 어노테이션(@Hidden)
    implementation(libs.springdoc.openapi.starter.webmvc.ui)

    // 영속성 테스트: Testcontainers PostgreSQL + Flyway 마이그레이션(G-D009). streaming과 같은 묶음이다
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway")
    testRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    testRuntimeOnly("org.postgresql:postgresql")
}
