// 도메인 모듈: 후원: 후원 요청·결제(TossPayments)·내역
// 의존성은 구현할 때 필요한 것만 추가한다. (backend/README.md 6장 "의존성 도입 계획")
plugins {
    id("yhs.domain-module-conventions")
}

dependencies {
    // 공통 기반: Spring Web(RestClient)·Boot 설정 바인딩을 다른 도메인 모듈과 같은 경로로 받는다
    implementation(project(":modules:global"))
}
