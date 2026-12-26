# comment — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `comment/` 항목과
  [modules/comment/build.gradle.kts](../../backend/modules/comment/build.gradle.kts) 주석(댓글: 방송·영상 댓글).
- 방송별 일반 댓글의 작성·조회·수정·삭제를 제공한다. 댓글 데이터와 그 생명주기를 소유하고, 방송 상태·회원 인증·실시간 채팅·결제·녹화는
  소유하지 않는다(기획안 [source-plan.md](source-plan.md) 6장, 경계 요지는 [module.md](module.md) 1장). 실시간 채팅과 별개이며 Chat의
  보관기간이 적용되지 않는다. 다시보기 화면에는 댓글을 보이지 않는다([CM-D028](decisions.md#1-확정-결정)).

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 비로그인 시청자 | 로그인하지 않은 사용자. 댓글 목록을 읽는다 |
| 로그인 회원 | 유효한 로그인 세션([GLOSSARY](../GLOSSARY.md) "로그인 세션")이 있는 회원. 댓글을 쓴다 |
| 작성자 | 자기 댓글을 수정·삭제하는 회원([CM-D003](decisions.md#1-확정-결정), 용어는 4장) |

## 3. 유스케이스

원문 기능 요구사항(CM-xx)과 담당 작업이다. 합격 기준은 [test-spec.md](test-spec.md), 작업은 [PROGRESS.md](PROGRESS.md)다.

| 유스케이스 | 원문 | 담당 |
| --- | --- | --- |
| 댓글 작성 | CM-01 | CM-W03, CM-FE-02 |
| 댓글 목록 | CM-02 | CM-W04, CM-FE-01 |
| 댓글 수정 | CM-03 | CM-W05, CM-FE-02 |
| 댓글 삭제 | CM-04 | CM-W05, CM-FE-02 |
| 방송 종료·중단 뒤 댓글 이용 | CM-05 | CM-W03, CM-W04 |
| 삭제된 방송의 댓글 처리 | CM-06 | CM-W03, CM-W04, CM-W05, CM-W06 |
| 댓글 보관(자동 만료 없음) | CM-07 | CM-W06 |

## 4. 모듈 용어

공통 용어(로그인 세션·방송 상태 등)는 [GLOSSARY.md](../GLOSSARY.md)를 따른다.

| 용어 | 뜻 |
| --- | --- |
| 댓글 | 방송 하나에 속한 일반 댓글 한 건. 방송 ID와 작성자 회원 ID로 다른 모듈 데이터를 가리킨다(ID 참조, [CM-D001](decisions.md#1-확정-결정)) |
| 작성자 | 댓글을 쓴 회원. 서버의 인증 정보로만 정하고 요청 본문 값은 쓰지 않는다(원문 CM-01·5장) |
| 예상 memberId | 뜻은 [GLOSSARY](../GLOSSARY.md#1-공통-용어)가 원본이다. Comment에서는 작성 요청의 `expectedMemberId`이고 작성자를 정하지 않는다([CM-D024](decisions.md#1-확정-결정)) |
| 삭제된 댓글 | 작성자가 지운 댓글. 행은 남기고 삭제 시각(`deleted_at`)을 기록하는 논리 삭제이며 공개 목록에서 제외한다(원문 CM-04, [CM-D001](decisions.md#1-확정-결정)) |
| 삭제된 방송의 댓글 | 방송이 논리 삭제돼 신규 작성·공개 조회가 막힌 댓글. 댓글 자체는 바뀌지 않으며(`deleted_at` 그대로) "삭제된 댓글"과 다른 상태다. 작성자의 수정·삭제도 막는다([CM-D006](decisions.md#1-확정-결정), [CM-D019](decisions.md#1-확정-결정)) |
