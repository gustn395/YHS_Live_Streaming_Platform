// 도메인 모듈: 채팅: STOMP/WebSocket 실시간 채팅
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: JPA 공통 설정(G-D010). 메시지 도메인·저장 기반(CH-BE-01)
    implementation(project(":modules:global"))
    // 다른 모듈 공개 계약만 쓴다: 방송 상태 조회(`broadcast.app.api`, BC-D056)·닉네임 일괄 조회(`member.app.api`, MB-D029).
    // 기록 조회(CH-BE-02). 경계는 app ModuleBoundaryTest가 검사한다
    implementation(project(":modules:broadcast"))
    implementation(project(":modules:member"))
    // 후원 확정 이벤트의 소비 포트를 구현한다(`donation.app.api`, CH-BE-12, DN-D013). donation은 chat을 참조하지 않는다
    implementation(project(":modules:donation"))
    // REST Spec(Swagger) 어노테이션(G-D008). broadcast·streaming과 같다
    implementation(libs.springdoc.openapi.starter.webmvc.ui)
    // 실시간 채팅 WebSocket/STOMP(CH-D015~D017, README 6장 Chat 시점). Simple Broker, SockJS 미사용
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    // STOMP 메시지 인가·CONNECT CSRF(Spring Security 메시징, CH-D015 (4)·CH-D017). 버전은 Spring Boot BOM이 정한다
    implementation("org.springframework.security:spring-security-messaging")
    // 회원 단위 전송 제한(CH-D025, Redis ZSET + Lua). member와 같은 Redis 연결을 쓴다. 버전은 Spring Boot BOM이 정한다
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    // 영속성 테스트: Testcontainers PostgreSQL + Flyway 마이그레이션(G-D009). streaming과 같은 묶음이다
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway")
    testRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    testRuntimeOnly("org.postgresql:postgresql")
}
