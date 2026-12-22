# frontend/broadcast — CONTEXT

FE broadcast 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 방송 도메인 용어(방송 상태 등)는 [broadcast CONTEXT.md](../../broadcast/CONTEXT.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- broadcast Backend 계약(공개 방송 목록 등)을 쓰는 화면다.
- BC-FE-01(Issue #73)은 공개 방송 목록 화면을 만들었다([FE-D093](decisions.md#1-확정-결정)~[FE-D098](decisions.md#1-확정-결정)).
- BC-FE-02(Issue #83)는 공개 방송 상세·상태별 표시·재연결 안내 화면을 만든다([FE-D101](decisions.md#1-확정-결정)~[FE-D104](decisions.md#1-확정-결정)). 표시하는 것은 Broadcast 비즈니스 상태이고 실제 미디어 연결 상태가 아니다.

## 2. 유스케이스

| 유스케이스 | 요지 |
| --- | --- |
| 공개 방송 목록 보기 | 브라우저 사용자가 로그인 없이 `/broadcasts`에서 진행 중인 방송을 보고, 검색어로 찾고, 페이지를 넘긴다([FE-D093](decisions.md#1-확정-결정)~[FE-D096](decisions.md#1-확정-결정)) |
| 공개 방송 상세 보기 | 브라우저 사용자가 로그인 없이 `/broadcasts/:id`에서 방송의 현재 상태(4가지)를 보고, 재연결 대기 중이면 마감까지 남은 시간을 안내받는다. 상태는 5초마다 서버에서 다시 받는다([FE-D101](decisions.md#1-확정-결정)~[FE-D104](decisions.md#1-확정-결정)) |

## 3. 모듈 용어

방송 용어는 [broadcast CONTEXT.md](../../broadcast/CONTEXT.md).

| 용어 | 뜻 |
| --- | --- |
| 갱신 실패 표시 | 방송 상세 갱신 조회가 실패해 마지막 성공 응답을 그대로 보여 주는 상태(코드의 `DetailView` `stale`, [FE-D102](decisions.md#1-확정-결정)). TanStack Query의 stale(`staleTime`이 지난 데이터)은 "재조회 대상 상태"로 따로 부르며, 캐시 삭제나 사용 불가를 뜻하지 않는다([RF-D023](../../refactoring/decisions.md#1-확정-결정)) |
