# frontend/donation — CONTEXT

FE donation 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 후원 용어는 [donation CONTEXT.md](../../donation/CONTEXT.md)를 따른다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- donation Backend 계약(후원 주문·승인·결제 포기 보고·내역·합계 REST)과 Toss 결제위젯 V2를 쓰는 화면이다([FE-D197](../decisions.md#1-확정-결정)).
- 금액·수신자·승인 결과의 최종 기준은 서버다. 화면은 결제 성공 Redirect만으로 후원을 완료로 보이지 않는다([DN-D006](../../donation/decisions.md#1-확정-결정)).

## 2. 유스케이스

DN-FE-01의 화면 세부는 [FE-D206~FE-D214](decisions.md#1-확정-결정), DN-FE-02는 [FE-D215~FE-D222](decisions.md#1-확정-결정), DN-FE-03은 [FE-D225~FE-D230](decisions.md#1-확정-결정)이다. 통합 E2E와 수동 회귀(DN-FE-04)는 [FE-D237~FE-D242](decisions.md#1-확정-결정)다([DN-D001](../../donation/decisions.md#1-확정-결정) (5)).

| 유스케이스 | 원문 | 작업 |
| --- | --- | --- |
| 후원 금액·메시지 입력, 주문 생성, 결제위젯 결제 요청, 결제 포기 보고 | D-01, D-02 | DN-FE-01 |
| 승인 요청과 결과(완료·처리 중·실패) 확인 | D-03 | DN-FE-02 |
| 방송 상세 후원 내역·합계 보기 | D-07, D-08 | DN-FE-03 |
| 주문 → 승인 → 내역·합계 → 채팅 후원 메시지 통합 확인 | 10장 | DN-FE-04 |

## 3. 모듈 용어

- 미정 (결정 전)
