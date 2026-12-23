# 설계 노트

## 1. ERD
```mermaid
erDiagram
    member ||--o| point_account : has
    member ||--o{ point_ledger : earns
    member ||--o{ orders : places
    orders ||--|{ order_item : contains
    product ||--o{ order_item : "sold as"
    orders ||--o| payment : "pg attempt"
    orders ||--o{ point_ledger : "USE / REFUND"

    point_account { bigint member_id PK
                    bigint balance "CHECK >= 0" }
    point_ledger  { bigint id PK
                    bigint order_id "UNIQUE(order_id,type)"
                    varchar type "CHARGE|USE|REFUND"
                    bigint amount
                    bigint balance_after }
    product       { bigint id PK
                    bigint price
                    int stock "CHECK >= 0" }
    orders        { bigint id PK
                    varchar order_no UK
                    varchar idempotency_key "UNIQUE(member_id,key)"
                    varchar request_hash
                    varchar status "PENDING|PAID|FAILED"
                    bigint total_amount
                    bigint point_amount
                    bigint pg_amount }
    payment       { bigint id PK
                    bigint order_id "UNIQUE"
                    varchar status "APPROVED|DECLINED|CANCELED" }
```
(실제 DDL: [schema.sql](schema.sql). 관계선은 물리 FK 7개(`ON DELETE RESTRICT`)로도 걸려 있다. MySQL 은 `schema.sql` 끝의 `ALTER TABLE`, H2 는 `src/main/resources/db/h2-foreign-keys.sql` 로 만든다.)

## 2. 선택 이유와 대안

| 문제 | 선택 | 대안 | 왜 이걸 골랐나 / 대안의 한계 |
|---|---|---|---|
| 재고·포인트 동시 차감 | **조건부 UPDATE** (`set stock = stock - ? where id = ? and stock >= ?`) | 비관적 락(`SELECT … FOR UPDATE`), 낙관적 락(`@Version`), Redis 분산락 | 검사와 차감이 한 문장이라 락 보유 시간이 가장 짧고 코드가 단순하다. 비관적 락은 읽기-검사-쓰기 3단계라 왕복이 늘고, 낙관적 락은 경합이 몰리는 재고에서 재시도 폭증, 분산락은 DB 하나로 해결되는 문제에 인프라를 추가한다. 재고가 "한 행에 몰리는" 핫로우가 되는 것은 한계(아래 §4). |
| 중복 주문 | **DB 유니크 `(member_id, idempotency_key)`** + 요청 지문 | Redis `SETNX`, 애플리케이션 락 | 최종 판정을 DB 제약에 맡기면 인스턴스가 여러 개여도 성립한다. Redis 는 TTL·장애 시 중복 허용 위험이 있고 DB 와 이중 관리가 된다. 지문을 같이 저장해 "같은 키, 다른 내용"은 422 로 구분한다. |
| PG 호출과 트랜잭션 | **Tx1 커밋 → PG 호출(트랜잭션 밖) → Tx2 확정/보상** | 하나의 트랜잭션 안에서 PG 호출 후 예외로 롤백 | 단일 트랜잭션은 구현이 쉽지만 PG 응답을 기다리는 동안 재고·포인트 행 락과 커넥션을 쥐고 있어 PG 지연이 곧 전체 장애가 된다. 대신 **보상 로직과 상태 머신**을 직접 책임져야 한다. |
| 응답 유실(타임아웃) | **PG 취소(망취소) 후 보상** | 타임아웃을 곧바로 실패로 처리 | PG 에는 승인이 남아 있을 수 있다. 취소 없이 보상만 하면 고객은 결제됐는데 주문은 실패하는 "유령 승인"이 생긴다. |
| 보상 이중 실행 | **상태 전이 CAS** (`update … where status='PENDING'`) + 원장 `(order_id,type)` 유니크 | 서비스 계층 if 검사 | if 검사는 동시 호출 사이에 뚫린다. 영향 행 수로 "내가 전이시켰는가"를 판정하고, 원장 유니크가 이중 환불의 마지막 방어선이다. |
| 데드락 | **락 순서 고정**: 주문 행 → 상품 행(id 오름차순) → 포인트 계정 행 | 순서 없이 처리 후 데드락 재시도 | 여러 상품 주문 시 상품 id 순으로 처리하면 교차 대기가 생기지 않는다. |
| 포인트 잔액 | **잔액(결과) + 원장(근거) 동시 기록** | 잔액만 / 원장 합계로만 계산 | 잔액만 있으면 분쟁 때 근거가 없고, 합계만 쓰면 조회가 느리다. `balance_after` 로 시점별 검증이 가능하고 테스트에서 `원장 합 == 잔액` 을 불변식으로 검사한다. |
| 물리 FK | **사용** (7개, `ON DELETE RESTRICT`) + 유니크·CHECK·애플리케이션 트랜잭션 | 논리 관계만 두고 FK 미사용 (처음에는 이쪽이었으나 변경) | 없는 주문·회원을 가리키는 행(고아 행)을 DB 가 막아 주길 원했고, 자식이 있는 부모를 지우려 하면 거절되게 하고 싶었다. 직접 확인해 보고 싶어서 도입했다. 확인한 것: `ForeignKeyTest` 2개가 H2·MySQL 모두에서 거절을 확인했고, FK 가 걸린 MySQL 8.4.13 에서 동시성 포함 전체 테스트를 반복 실행(21개 4회, 복구 배치 추가 후 29개 3회)해 모두 통과했으며 테스트 결과와 InnoDB 상태에서 데드락 기록이 없었다. 트레이드오프: 보상·이관·배치 시 삭제/적재 순서 제약이 생기고, InnoDB 는 자식 행 삽입 시 부모 행에 공유 락을 잡는다(문서 기준 설명이며 이 프로젝트에서 락 대기로 직접 확인한 것은 아님). 4회 실행이라 교착 가능성을 배제하지는 못한다. H2 는 엔티티에 연관관계 매핑이 없어 Hibernate 가 FK 를 만들지 않으므로 별도 SQL 스크립트로 추가했다. |
| 테스트 DB | **H2(인메모리)** 기본, MySQL 은 docker-compose | Testcontainers | 로컬에서 Docker 없이 바로 돌도록 H2 를 기본으로 했다. 같은 테스트를 MySQL 8.4.13 에서도 실행해 확인했다(21개 4회, 복구 배치 추가 후 29개 3회 통과). NAIVE 기준선은 H2 에서만 측정했다.

## 3. 상태 머신
```
PENDING ──(PG 승인/포인트 전액)──▶ PAID
   │
   └──(거절/타임아웃/확정 실패)──▶ FAILED   (재고 복구 + 포인트 환불 + PG 취소)
```
PAID, FAILED 는 종단 상태다. 전이는 `OrderRepository.transition` 의 조건부 UPDATE 로만 일어난다.

## 4. 후속설계
- **PENDING 복구 배치(구현됨)**: 오래된 PENDING 을 찾아 PG 승인 상태를 조회하고, 승인이 살아 있으면 취소한 뒤 보상한다. 취소가 실패하면 주문을 PENDING 으로 남겨 다음 실행에서 재시도한다(취소가 보상보다 먼저인 이유: 보상을 먼저 하면 취소 실패 건을 다시 찾을 수 없다). 보상은 PENDING→FAILED 조건부 전이로 시작해 여러 번·동시에 실행해도 한 번만 반영된다. 승인이 살아 있는 오래된 주문은 확정하지 않고 취소 + 보상한다(기존 실패 처리와 같은 방향, 확정은 비즈니스 결정). 기준 시간은 정상 요청이 끝나는 시간보다 충분히 길어야 한다(기본 10분). PG 가 mock 이라 승인 조회의 실제 응답은 검증하지 못했다.스케줄러(@Scheduled) 연결은 자동 테스트하지 않았고 복구 로직만 테스트했다.

## 5. 알려진 한계 / 다음 단계
- **핫로우**: 한 상품 행에 주문이 몰리면 행 락 대기가 쌓인다. 인기 상품은 재고를 N 개 슬롯으로 쪼개거나 큐잉 방식을 고려해야 한다 (미구현).
- **대사 배치**: 보상까지 실패한 PENDING 주문을 찾아 PG 조회·취소하는 배치가 없다.
- **PG 웹훅/부분 취소**: 다루지 않았다.
- **CONCURRENCY NAIVE 모드**: `mall.concurrency-mode=NAIVE` 는 개선 전 재현용이며 운영에서 쓰면 안 된다. 경합 구간을 넓히려고 `naive-delay-ms=3` 을 쓴다는 점을 증거 파일에 같이 남긴다.
