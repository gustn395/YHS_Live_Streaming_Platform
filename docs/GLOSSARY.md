# GLOSSARY

두 모듈 이상이 쓰는 용어의 원본이다. 한 모듈에서만 쓰는 용어는 그 모듈 `CONTEXT.md` 4장에 둔다.
작성 규칙: [docs/INDEX.md 4장](INDEX.md#4-작성-규칙)

## 1. 공통 용어

| 용어 | 뜻 | 쓰는 모듈 |
| --- | --- | --- |
| 예상 memberId(expected memberId) | 화면이 확인한 회원의 memberId. 요청에 실어 로그인한 회원(인증 주체)과 같은지 확인하는 데만 쓰는 보조 검증 값이다. 인증·인가 수단이 아니며 대상 회원·작성자·소유자를 정하지 않는다([G-D026](policy.md#3-공통-결정-이력)) | member(모든 기기 로그아웃·탈퇴·닉네임 변경), comment(댓글 작성), broadcast(방송 생성), frontend(전송) |
| 로그인 세션(login session) | 로그인을 마친 회원의 인증 상태 한 건. sessionId로 식별하며, 서버의 허용 목록에 있을 때만 유효하다. 서블릿 HttpSession과 다른 개념이다 | global(검증 계약), member(발급·저장) |
| 방송 상태(broadcast status) | 방송의 비즈니스 상태 READY·LIVE·INTERRUPTED·ENDED. 실제 미디어 연결 상태와 다른 개념이며, 실제 송출 확인 결과를 받아 broadcast가 확정한다 | broadcast(확정), streaming(전이 요청), chat·donation·recording(조회·이벤트) |
| 송출 세션(stream session) | 방송자의 송출 연결 한 건. 세션 ID(UUID)로 식별하며 재연결하면 새 세션이 생긴다. 이전 세션의 이벤트는 현재 방송 상태를 바꾸지 않는다 | streaming(생성·검증), broadcast(현재 세션 ID·사용한 세션 기록 보관) |
| 재연결 마감(reconnect deadline) | 비정상 중단 시각 + 180초. 이 시각 전(`now < 마감`)에만 재연결할 수 있다. broadcast가 정하고 저장하며 다른 모듈은 받은 값만 쓴다 | broadcast(정의), streaming·frontend(표시·사용) |
| 송출 자격증명 | 방송자가 송출(Publish)할 때 미디어 서버에 내는 방송별 단기 비밀값. 회원 로그인 토큰과 다른 값이며 비밀이다. 송출 경로 식별자(비밀 아님)와 다르다 | streaming(발급·검증·폐기), broadcast(송출 허용 판정) |
| 송출 경로 식별자 | 방송마다 만드는 비밀이 아닌 송출 경로 이름. 송출 자격증명(비밀, streaming 소유)과 다른 값이다 | broadcast(생성), streaming(경로 매핑), recording(녹화 파일의 방송 확인) |
| 클라이언트 IP | 요청 제한에서 요청을 보낸 쪽으로 판정한 주소. 서버에 직접 연결한 주소(직전 홉)와 다를 수 있으며, 신뢰 프록시가 전달한 값으로만 바뀐다 | member(판정·제한), streaming(실측 환경의 IP 보존) |
| 신뢰 프록시 | 클라이언트 IP를 전달하는 헤더를 믿는 직전 홉. 설정한 주소 대역으로만 정하고, 그 밖의 홉이 보낸 헤더는 읽지 않는다 | member(설정·판정), streaming(실측 환경 구성) |
| 다시보기(replay) | 끝난 방송의 녹화가 공개되어 시청자가 볼 수 있는 영상. 처리 중이거나 공개가 보류된 녹화는 다시보기가 아니다 | recording(소유), frontend(표시), comment(댓글을 보이지 않는 대상) |
| 녹화 타임라인(recording timeline) | 다시보기의 영상 위치와 방송 당시 실제 시각의 대응 관계. 중단 구간을 건너뛰므로 둘의 차이는 일정하지 않다 | recording(생성), frontend(사용) |
| Chat Replay | 방송 당시의 채팅을 다시보기의 영상 위치에 맞춰 보이는 것. 채팅을 새로 저장하거나 전송하지 않는다 | recording(타임라인), chat(시각 기준 조회), frontend(조합) |
