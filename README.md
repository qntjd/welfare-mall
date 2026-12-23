# Welfare Mall — 복지포인트 주문·결제 정합성 미니 프로젝트

> 복지포인트(+PG 혼합결제)로 상품을 주문하는 작은 몰입니다. 화면이나 기능 수가 아니라
> **"동시에 몰려도, 결제가 실패해도 재고·포인트가 어긋나지 않는가"** 를 증명하는 것이 목표입니다.

| 항목 | 내용 |
|---|---|
| 기간 | 2026-12-18 ~ 12-24 (7일 이내, 1인) |
| 역할 | 설계 판단, 테스트 실행·검증, 실패 원인 분석, 문서화는 직접 수행. 초안 코드는 Claude 로 작성 (제안·검증·수정 내역은 [docs/ai-usage.md](docs/ai-usage.md)) |
| 스택 | Java 17, Spring Boot 3.5, Spring Data JPA, Gradle, H2(기본 테스트) · MySQL 8.4(docker-compose, 프로필 `mysql`) |
| 규모 | 엔티티 7개, API 6개, 테스트 클래스 9개 |

## 1. 목표
1. 재고·포인트가 **동시 주문에서도 음수가 되거나 초과 판매되지 않는다.**
2. 같은 주문 요청이 **재시도·동시 중복으로 와도 한 번만 처리**된다.
3. **PG 결제가 실패·타임아웃돼도** 재고·포인트가 원래대로 복구되고, PG에 승인이 남지 않는다.

## 2. 범위
- **In**: 상품 조회, 포인트 충전/조회/원장, 주문(포인트·PG 혼합결제), 멱등키, 모의 PG(승인/거절/응답유실), 실패 보상, 오래된 PENDING 복구 배치, 동시성 테스트
- **Out**: 로그인/권한, 장바구니, 배송, 쿠폰, 화면(UI), 실제 PG 계약 연동, 부분 취소, Redis/MQ
- 모의 PG는 **연동 경계(`PaymentGateway`)와 실패 처리 로직**을 검증하기 위한 대역입니다. 실제 PG 샌드박스 연동은 구현체 1개 추가로 확장하도록 분리해 두었습니다.

## 3. 측정 지표
| # | 지표 | 합격 기준 | 측정 방법 | 결과 |
|---|---|---|---|---|
| M1 | 초과 판매 | 0건 (재고 10, 50명 동시) | `ConcurrencyTest` | **달성**: PAID 10 / OUT_OF_STOCK 40, 재고 0 ([원문](docs/evidence/concurrency-stock-safe.txt)) |
| M2 | 포인트 음수/이중 차감 | 0건, 원장 합계 = 잔액 | `ConcurrencyTest` | **달성**: 20건 중 PAID 10, 잔액 0 = 원장 0, 전체 잔액 합 일치 ([원문](docs/evidence/concurrency-points-safe.txt)) |
| M3 | 중복 주문 | 같은 키 20요청 → 주문 1건 | `IdempotencyTest` | **달성**: 주문 1건, 응답 orderNo 1종, 차감 1회 ([원문](docs/evidence/idempotency-concurrent.txt)) |
| M4 | 실패 복구율 | PG 거절·타임아웃·확정실패 100% 복구, PENDING 잔존 0 | `PaymentRollbackTest`, `ConfirmFailureTest`, `ConcurrencyTest` | **달성**: 3가지 실패 모두 재고·포인트 복구 + PG 승인 CANCELED, 혼합 40건 후 PENDING 0 ([거절](docs/evidence/rollback-pg-declined.txt) · [타임아웃](docs/evidence/rollback-pg-timeout.txt) · [확정실패](docs/evidence/rollback-confirm-failure.txt) · [혼합](docs/evidence/concurrency-mixed-safe.txt)) |
| M5 | 개선 전/후 비교 | NAIVE 구현에서 깨짐 재현 → SAFE 에서 0 | `./gradlew baselineTest` vs `test` | **재현 + 해소**: NAIVE 는 재고 10에 50건 성공(초과 판매 40건, 재고는 9로 표시), 포인트 20건 성공(정상 10건), 잔액 8,000~9,000 vs 원장 -10,000(2회 실행, 불일치 18,000 / 19,000. 값은 실행마다 달라짐) SAFE 는 모두 0 ([재고](docs/evidence/baseline-stock-naive.txt) · [포인트](docs/evidence/baseline-points-naive.txt)) |
| M6 | 처리 시간(참고) | 기준 없음, 환경과 함께 기록 | 각 증거 파일의 `elapsedMs` | 재고 50건 43→78ms · 포인트 20건 88→181ms · 혼합 40건 190→376ms · 동일키 20건 48→136ms (2회 실행, 1회차→2회차. 실행마다 2~3배 차이) |
| M7 | PENDING 복구 (추가, 12-23) | 오래된 PENDING 20건 동시 복구 → 주문당 1회 복구, PENDING 잔존 0 | `PendingRecoveryTest` | **달성**: 20건 모두 FAILED, PENDING 0, 재고 100, 환불 원장 20행, PG 취소 10건·결제 기록 10행 ([H2](docs/evidence/recovery-pending-concurrent.txt) · [MySQL](docs/evidence/mysql/recovery-pending-concurrent.txt)) |

> 결과 칸은 **실제로 돌린 뒤에만** 채웁니다. 원문은 [docs/evidence/](docs/evidence/) 에 테스트가 자동 저장합니다.

## 4. 처리 흐름
```
POST /api/orders (Idempotency-Key)
 ├─ Tx1 reserve  : 멱등키 확인 → 주문 PENDING → 재고 차감(조건부 UPDATE) → 포인트 차감 + 원장   [커밋]
 ├─ (트랜잭션 밖) : PG 승인 요청   ← 느린 외부 호출 동안 DB 락/커넥션을 쥐지 않는다
 ├─ 성공 → Tx2 confirmPaid : PENDING → PAID, 결제 기록
 └─ 실패/타임아웃/확정실패 → (PG 취소) → Tx2 compensate : PENDING → FAILED, 재고 복구, 포인트 환불
```
핵심 장치: 조건부 UPDATE(`stock >= qty`) · `(member_id, idempotency_key)` 유니크 · `(order_id, type)` 원장 유니크 · 상태 전이 CAS(`PENDING→…`) · 락 순서 고정 · DB CHECK · 물리 FK 7개(`ON DELETE RESTRICT`).
오래 `PENDING` 으로 남은 주문(보상 실패·프로세스 중단)은 복구 배치가 PG 승인 조회 → 취소 → 보상으로 정리합니다 (스케줄러는 기본 꺼짐, §7).
설계 근거와 대안 비교는 [docs/design.md](docs/design.md), 스키마는 [docs/schema.sql](docs/schema.sql).

## 5. 실행
```bash
./gradlew test                 # 정합성 검증 (SAFE 구현)
./gradlew baselineTest         # 개선 전(NAIVE) 재현 — 깨지는 것이 정상
./scripts/run-and-capture.sh   # 위 둘을 순서대로 실행하고 로그 원문을 docs/evidence/ 에 저장

./gradlew bootRun --args='--spring.profiles.active=demo'   # H2 + 샘플 데이터
docker compose up -d && ./gradlew bootRun --args='--spring.profiles.active=mysql,demo'   # MySQL
```
```bash
curl -i -X POST localhost:8080/api/orders -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d '{"memberId":1,"items":[{"productId":1,"quantity":2}],"usePoint":5000,"paymentToken":"tok_success"}'
# paymentToken: tok_success(승인) | tok_decline(거절) | tok_timeout(응답 유실)
```

Windows PowerShell:
```powershell
$body = '{"memberId":1,"items":[{"productId":1,"quantity":2}],"usePoint":5000,"paymentToken":"tok_success"}'
Invoke-WebRequest -UseBasicParsing -Method Post -Uri http://localhost:8080/api/orders -ContentType "application/json" -Headers @{"Idempotency-Key"="demo-1"} -Body $body | Select-Object StatusCode, Content
```
첫 호출은 `201 PAID`, 같은 `Idempotency-Key` 로 다시 호출하면 `200` 과 같은 주문번호가 돌아오고 재고는 한 번만 줄어듭니다.

## 6. 결과 요약
- **측정 환경**: Windows 11 amd64, Java 17.0.17, 16 코어, H2 인메모리, 2026-12-18, **각 시나리오 1회 실행(증거 파일 기준), 전체 테스트는 5회 반복 통과**
- SAFE 구현에서 M1~M4 기준을 모두 충족했습니다. 원문은 [docs/evidence/](docs/evidence/) 에 있습니다.
- **개선 전(NAIVE) 비교**: 락 없는 구현에서는 같은 시나리오가 깨졌습니다. 이 테스트가 버그를 실제로 잡아낸다는 근거입니다. 다만 읽기와 쓰기 사이에 3ms 지연(`naive-delay-ms=3`)을 넣어 경합 구간을 넓힌 상태이며, 실제 서비스에서 같은 비율로 깨진다는 뜻은 아닙니다.
- **관찰**: NAIVE 에서 재고는 음수가 되지 않고 9로 남았고 포인트 잔액도 음수가 되지 않았습니다. DB `CHECK(>= 0)` 는 갱신 손실(lost update)이 값을 덮어쓰는 경우를 잡지 못합니다. 원장 합계와 잔액이 어긋난 것으로 비로소 드러났고, 그래서 원장 불변식 검사를 테스트에 넣었습니다.
- **반복 실행**: `gradlew test --rerun-tasks` 5회 연속 전부 통과 (2026-12-18, 같은 환경). 횟수가 적으므로 "안정적임"이 아니라 "5회 중 실패 없음"으로 읽어야 합니다.
- **MySQL 확인**: M1~M4 를 MySQL 8.4.13 에서도 확인했습니다. FK 7개를 건 상태로 전체 테스트를 반복 실행해(21개 4회, 복구 배치 추가 후 29개 3회) 모두 통과했고, 테스트 결과와 InnoDB 상태에서 데드락 기록은 없었습니다 ([원문](docs/evidence/mysql/)). 반복 횟수가 적고 실행 시간은 성능 수치로 쓰지 않습니다.
- `elapsedMs` 는 동시 시작부터 전부 끝날 때까지의 시간이며, 인메모리 DB·단일 실행이라 처리량(TPS) 주장에는 쓰지 않습니다. 같은 시나리오도 실행마다 2~3배 달라졌습니다.

## 7. 알려진 한계
- **PENDING 복구 배치(구현, 스케줄러는 기본 꺼짐)**: 보상까지 실패하거나 프로세스가 중단돼 오래(기본 10분 이상) `PENDING` 으로 남은 주문을 (status, created_at) 조건으로 찾아 PG 승인 조회 → 취소 → 보상으로 정리합니다 (인덱스 `idx_orders_status_created` 가 있으나 실행 계획은 확인하지 않았습니다). PG 취소가 실패하면 주문을 `PENDING` 으로 남겨 다음 실행에서 다시 시도하고, 여러 번·동시에 실행해도 주문당 한 번만 복구됩니다 (`PendingRecoveryTest` 8개, H2·MySQL 8.4.13 통과). 한계: PG 는 mock 이라 승인 조회 API 의 실제 응답·지연은 검증하지 못했고, `@Scheduled` 연결(`mall.recovery.enabled=true`)은 자동 테스트하지 않았습니다(복구 로직만 테스트). 승인이 살아 있는 오래된 주문은 확정하지 않고 취소 + 보상하는 정책을 택했으며(확정은 비즈니스 결정), 주기·기준 시간 튜닝과 알림은 하지 않았습니다.
- 모의 PG 이므로 실제 PG의 웹훅·부분취소·중복 승인 응답은 다루지 않습니다.
- 동시성 기본 수치는 H2(인메모리) 기준입니다. MySQL 8.4.13 에서도 같은 테스트가 통과했지만 (`docs/evidence/mysql/`) NAIVE 기준선은 H2 에서만 측정했고 반복 횟수가 적습니다.
- 단일 인스턴스 가정입니다. 멱등키·재고·포인트 정합성은 DB 제약에 의존하므로 다중 인스턴스에서도 성립하지만 별도 검증하지 않았습니다.

## 8. 문서
[설계](docs/design.md) · [트러블슈팅](docs/troubleshooting.md) · [AI 활용](docs/ai-usage.md) · [증거](docs/evidence/) · [일정](docs/plan.md) · [SQL 노트](docs/sql-notes.md)