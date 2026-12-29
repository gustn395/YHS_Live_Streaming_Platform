// 실행 모듈: Spring Boot 진입점, 설정, 도메인 모듈 조립, WAR 패키징
plugins {
    id("yhs.java-conventions")
    war
    alias(libs.plugins.spring.boot)
}

base {
    // 산출물: build/libs/yhs-live-streaming-backend-<version>.war (실행 가능), -plain.war (외부 Tomcat 배포용)
    archivesName = rootProject.name
}

// 채팅 부하 측정 도구와 별도 프로세스 서버 실행기(CH-D059). 수동 태스크 chatLoadTest로만 측정하고 build·check·WAR에는 넣지 않는다.
// 컴포넌트 스캔에 테스트 구성이 섞이지 않도록 test와 다른 소스 세트로 둔다. 판정 코드의 단위 테스트와 서버 재시작 테스트(CH-T038)가 이 코드를 쓴다.
val loadTest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations["loadTestImplementation"].extendsFrom(configurations.implementation.get())
configurations["loadTestRuntimeOnly"].extendsFrom(configurations.runtimeOnly.get(), configurations["providedRuntime"])

dependencies {
    // 공통 기반 + 도메인 모듈 조립
    implementation(project(":modules:global"))
    implementation(project(":modules:member"))
    implementation(project(":modules:broadcast"))
    implementation(project(":modules:streaming"))
    implementation(project(":modules:chat"))
    implementation(project(":modules:comment"))
    implementation(project(":modules:donation"))
    implementation(project(":modules:recording"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // 관리 화면 JSP(BC-D037, README 7장 검증 조합). 외부 Tomcat은 자체 Jasper를 쓰므로 providedRuntime.
    providedRuntime("org.apache.tomcat.embed:tomcat-embed-jasper")
    implementation("jakarta.servlet.jsp.jstl:jakarta.servlet.jsp.jstl-api")
    implementation("org.glassfish.web:jakarta.servlet.jsp.jstl")

    // DB: Flyway 마이그레이션(각 모듈의 db/migration), PostgreSQL 드라이버(G-D010). 접속 정보는 SPRING_DATASOURCE_* 환경변수
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    // 통합 테스트: MockMvc 자동 구성, 인증 사용자 요청(spring-security-test). Boot 4는 테스트 지원이 기술별 스타터로 나뉘었다.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    // DB 연동 테스트: Testcontainers PostgreSQL(G-D009). 로컬 실행에는 Docker가 필요하다.
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // Redis(로그인 세션·OTP·요청 제한) 통합 테스트: Testcontainers GenericContainer + 테스트 정리용 StringRedisTemplate
    testImplementation("org.springframework.boot:spring-boot-starter-data-redis")
    // 가짜 OIDC 공급자의 ID Token 서명(테스트 전용, MB-D023). Nimbus는 이 모듈을 통해 BOM이 정한 버전으로 들어온다
    testImplementation("org.springframework.security:spring-security-oauth2-jose")
    // 채팅 WebSocket 통합 테스트(CH-D019 (2)): 서버 쪽 Topic 발행(SimpMessagingTemplate)·인바운드 채널 확인. 런타임은 chat 모듈이 가져온다
    testImplementation("org.springframework:spring-messaging")
    // 느린 연결의 쓰기를 멈추는 세션 대역(CH-T052). spring-messaging처럼 컴파일에만 필요하고 런타임은 chat 모듈이 가져온다
    testImplementation("org.springframework:spring-websocket")
    // 테스트가 읽는 응답 DTO의 @Schema(requiredMode) enum 값 해석용(RF-D021). 모듈은 springdoc을 implementation으로 두어 테스트 컴파일
    // 클래스패스에 어노테이션이 없으면 javac가 "unknown enum constant" 경고를 낸다. 버전 중복을 피하려고 swagger-annotations 단독 좌표 대신
    // 같은 springdoc alias를 쓰고, 런타임·운영 의존성과 모듈 공개 범위는 바꾸지 않는다(testCompileOnly)
    testCompileOnly(libs.springdoc.openapi.starter.webmvc.ui)
    // 모듈 경계 검사(G-D015): 다른 모듈은 member.app.api만 참조, global은 도메인 모듈을 참조하지 않음
    testImplementation(libs.archunit.junit5)

    // 부하 측정 도구: 측정 전용 PostgreSQL·Redis 컨테이너, 브로커 조회 캐시·구독 확인(CH-D059). test는 판정 코드와 서버 실행기를 쓴다
    "loadTestImplementation"("org.testcontainers:testcontainers-postgresql")
    "loadTestImplementation"("org.springframework:spring-messaging")
    "loadTestImplementation"("org.springframework:spring-websocket") // 서버가 한도 초과로 끊은 연결 수(CH-D065)
    testImplementation(loadTest.output)

    // 외부 Tomcat에 배포할 때 컨테이너가 제공하는 런타임은 plain WAR에서 빠지도록 providedRuntime으로 둔다.
    // (실행 가능한 WAR에는 WEB-INF/lib-provided로 포함되어 java -jar 실행이 된다)
    providedRuntime(platform(libs.spring.boot.dependencies))
    providedRuntime("org.springframework.boot:spring-boot-starter-tomcat-runtime")
}

// WAR 모듈이므로 쓰지 않는 -plain.jar는 만들지 않는다.
tasks.named<Jar>("jar") {
    enabled = false
}

// 별도 프로세스로 띄우는 서버의 클래스패스. 테스트 클래스를 뺀 운영 코드 + 서버 실행기다.
val loadTestClasspath = loadTest.runtimeClasspath

/** 클래스패스를 파일로 넘긴다. 값을 그대로 -D로 주면 Windows 명령줄 한도(32,767자)를 넘어 프로세스가 뜨지 않는다. */
fun <T> T.passServerClasspath(property: String) where T : Task, T : JavaForkOptions {
    doFirst {
        val file = temporaryDir.resolve("server-classpath.txt")
        file.writeText(loadTestClasspath.asPath)
        systemProperty(property, file.path)
    }
}

tasks.test {
    // 기본 512MB로는 캐시된 Spring 컨텍스트가 힙을 채워 Full GC가 반복된다(GC 뒤 사용량 최대 766MB, 2026-12-24 측정)
    maxHeapSize = "1536m"
    inputs.files(loadTestClasspath).withNormalizer(ClasspathNormalizer::class)
    passServerClasspath("chatload.server-classpath-file")
}

// OpenAPI 스냅샷(RF-D020). 커밋된 docs/api/openapi.json을 test 태스크 입력으로 둬서 스냅샷만 바뀌어도 증분 실행에서 비교가 생략되지 않게 한다.
// 비교 테스트(OpenApiSnapshotTest)는 읽기만 한다. 갱신은 openApiSnapshot 태스크만 한다(docs/api/README.md).
val openApiSnapshotFile = rootProject.layout.projectDirectory.file("../docs/api/openapi.json").asFile
tasks.test {
    inputs.files(openApiSnapshotFile).withPropertyName("openApiSnapshot").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("openapi.snapshot.file", openApiSnapshotFile.absolutePath)
}

tasks.register<Test>("openApiSnapshot") {
    systemProperty("openapi.snapshot.file", openApiSnapshotFile.absolutePath)
    group = "documentation"
    description = "springdoc 명세로 docs/api/openapi.json을 다시 만든다(계약을 바꾼 뒤 수동 실행)"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("com.yhs.livestreaming.openapi.OpenApiSnapshotTest") }
    systemProperty("openapi.snapshot.update", "true")
    outputs.file(openApiSnapshotFile)
    outputs.upToDateWhen { false }
}

// 채팅 부하 측정(CH-T034). 실행 방법은 docs/chat/module.md "부하 측정 도구". 예: ./gradlew :app:chatLoadTest --args="--runs=1000x20@0"
tasks.register<JavaExec>("chatLoadTest") {
    group = "verification"
    description = "채팅 부하 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "chatload.ChatLoadMain"
    jvmArgs("-Xms2g", "-Xmx2g")
    passServerClasspath("chatload.server-classpath-file")
    outputs.upToDateWhen { false }
}

// RF-01 BE 성능 기준선(RF-D011). perf 프로파일 서버를 띄워 잰다(RF-D012). 보고서는 build/perf/. 예: ./gradlew :app:perfBaseline
tasks.register<JavaExec>("perfBaseline") {
    group = "verification"
    description = "BE 성능 기준선 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "perfload.PerfBaselineMain"
    workingDir = projectDir
    passServerClasspath("perfload.server-classpath-file")
    outputs.upToDateWhen { false }
}

// RF-04 BE 성능·리소스 측정(RF-D022). 묶음마다 한 번 실행, 반복은 --run만 바꿔 다시 실행한다.
// 예: ./gradlew :app:perfRf04 --args="--suite=list --dist=E2 --run=1", 집계: --args="--aggregate=build/perf"
tasks.register<JavaExec>("perfRf04") {
    group = "verification"
    description = "RF-04 BE 성능·리소스 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "perfload.PerfRf04Main"
    workingDir = projectDir
    passServerClasspath("perfload.server-classpath-file")
    outputs.upToDateWhen { false }
}

// RF-07 BE 측정(RF-D026 (4)~(6)). stop: 종료 응답(MediaMTX 대역), session: 송출 세션 조회·Hook·인덱스 후보. 반복은 --run만 바꿔 다시 실행한다.
// 예: ./gradlew :app:perfRf07 --args="--suite=stop --run=1", --args="--suite=session --dist=D1 --run=1"
tasks.register<JavaExec>("perfRf07") {
    group = "verification"
    description = "RF-07 BE 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "perfload.PerfRf07Main"
    workingDir = projectDir
    passServerClasspath("perfload.server-classpath-file")
    outputs.upToDateWhen { false }
}

// RF-08 Chat·Comment 측정(RF-D029). SEND·구독·접속자 수. 예: ./gradlew :app:chatRf08 --args="--plan=focus,spread --run=1"
tasks.register<JavaExec>("chatRf08") {
    group = "verification"
    description = "RF-08 채팅 전송·구독·접속자 수 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "chatload.Rf08Main"
    jvmArgs("-Xms2g", "-Xmx2g")
    passServerClasspath("chatload.server-classpath-file")
    outputs.upToDateWhen { false }
}

// RF-08 채팅 기록·댓글 목록과 인덱스 후보 측정(RF-D029). 예: ./gradlew :app:perfRf08 --args="--runs=1-5"
tasks.register<JavaExec>("perfRf08") {
    group = "verification"
    description = "RF-08 채팅 기록·댓글 목록 측정(수동 실행 전용, Docker 필요)"
    classpath = loadTestClasspath
    mainClass = "perfload.PerfRf08Main"
    workingDir = projectDir
    passServerClasspath("perfload.server-classpath-file")
    outputs.upToDateWhen { false }
}
