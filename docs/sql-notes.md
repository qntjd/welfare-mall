# SQL 노트 
## 1. 핵심 SQL 4개

### (1) 재고 조건부 차감 — 검사와 차감을 한 문장으로
```sql
UPDATE product SET stock = stock - :qty WHERE id = :id AND stock >= :qty;
-- 영향 행 1 = 성공, 0 = 재고 부족 (애플리케이션은 영향 행 수만 본다)
```
### (2) 포인트 조건부 차감
```sqlgit add docs\sql-notes.md
UPDATE point_account SET balance = balance - :amount WHERE member_id = :memberId AND balance >= :amount;
```
### (3) 주문 상태 전이 (CAS) — 보상·확정이 두 번 실행되지 않게
```sql
UPDATE orders SET status = 'FAILED', fail_reason = :reason, updated_at = :now
 WHERE id = :id AND status = 'PENDING';
-- 영향 행 1 = 내가 전이시켰다 → 보상 진행 / 0 = 이미 끝난 주문 → 아무것도 안 함
```
### (4) 멱등 키 — 유니크 제약이 최종 판정
```sql
INSERT INTO orders (order_no, member_id, idempotency_key, ...) VALUES (...);
-- UNIQUE (member_id, idempotency_key) 위반 = 같은 요청의 중복 → 기존 주문을 조회해 반환
```

## 2. 왜 이것으로 충분한가
- `UPDATE ... WHERE` 는 대상 행에 **배타 락**을 잡고 최신 값으로 조건을 다시 평가한다. 동시 요청은 행 락에서 줄을 서고, 뒤 요청은 앞 요청이 커밋한 값을 보고 조건을 판단한다.
- `SELECT 후 UPDATE`(NAIVE) 는 두 요청이 같은 값을 읽을 수 있어 갱신 손실이 난다 → `docs/evidence/baseline-*.txt` 가 그 결과다.
- 락 보유 시간은 "트랜잭션 시작 ~ 커밋"이다. 그래서 PG 호출(느림)을 트랜잭션 밖에 뒀다.

## 3. 실제 실행 SQL (H2 2.3.232, Hibernate 6.6.15, 2026-12-18, `OrderFlowTest`)
수집 명령은 `SPRING_JPA_SHOW_SQL=true` 환경변수를 주고 `gradlew test --tests "...OrderFlowTest" -i` 를 실행한 것이다. 전체 원문은 `docs/evidence/sql-log-orderflow.txt`.

**재고 조건부 차감**
```sql
update product p1_0 set stock=(p1_0.stock-cast(? as integer))
 where p1_0.id=? and p1_0.stock>=?
```
**포인트 조건부 차감**
```sql
update point_account pa1_0 set balance=(pa1_0.balance-cast(? as bigint))
 where pa1_0.member_id=? and pa1_0.balance>=?
```
**주문 상태 전이 (CAS)**
```sql
update orders o1_0 set status=?, fail_reason=?, updated_at=?
 where o1_0.id=? and o1_0.status=?
```
**생성된 제약 (DDL 일부)**
```sql
constraint uk_orders_member_idem unique (member_id, idempotency_key)
constraint uk_ledger_order_type  unique (order_id, type)
check (stock >= 0)      -- product
check (balance >= 0)    -- point_account
```

### 로그에서 확인한 것
1. **설계한 SQL 이 그대로 나간다.** JPQL 벌크 UPDATE 가 `... where id=? and stock>=?` 형태로 변환됐고, `SELECT ... FOR UPDATE` 는 한 번도 나오지 않는다. 락은 UPDATE 문이 직접 잡는다.
2. **문장 순서가 락 순서와 같다.** 포인트 부족 시나리오에서 `insert orders → update product → insert order_item → update point_account(영향 행 0 → 예외)` 순서였고, 이후 `orders`·`order_item` 이 모두 0건으로 롤백됐다. 여러 상품 시나리오에서도 상품 UPDATE 가 id 오름차순으로 나갔다.
3. **PG 호출 구간에는 SQL 이 없다.** 혼합결제의 Tx1 은 9문장(조회 3 + INSERT/UPDATE 6)에서 끝나고, PG 승인 후 Tx2 는 `select orders → update orders(PENDING→PAID) → insert payment → select orders` 4문장이다.
4. **개선 여지(미적용)**: 주문 1건에 회원 존재 확인(`select count(*) from member`), 상품 단건 조회, 확정 전후 주문 재조회 등 조회가 여러 번 나간다. 정합성과 무관하고 병목 증거도 없어 이번 범위에서는 그대로 두었다.
5. `status`, `type` 컬럼이 H2 에서 `enum(...)` 으로 생성됐다. `docs/schema.sql`(MySQL)은 `VARCHAR(10)` 이므로 두 DB 의 타입이 다르다는 점을 기록해 둔다.

### 3-2. 같은 테스트를 MySQL 8.4.13 에서 실행했을 때 (2026-12-18, `OrderFlowTest`, 프로필 `mysql`)
수집 명령은 3절과 같고 `SPRING_PROFILES_ACTIVE=mysql` 만 추가했다. 원문은 `docs/evidence/sql-log-orderflow-mysql.txt`. 4개 테스트가 모두 통과했다.
```sql
update product p1_0 set stock=(p1_0.stock-?) where p1_0.id=? and p1_0.stock>=?
update point_account pa1_0 set balance=(pa1_0.balance-?) where pa1_0.member_id=? and pa1_0.balance>=?
update orders o1_0 set status=?, fail_reason=?, updated_at=? where o1_0.id=? and o1_0.status=?
```
H2 와의 차이: ① `cast(? as integer)` 가 없고 ② `insert` 에 `id` 컬럼과 `default` 가 없다 (MySQL 의 `AUTO_INCREMENT` 사용). 조건부 UPDATE 의 모양과 문장 순서(`insert orders → update product → insert order_item → update point_account`)는 같다.
이 SQL 은 Hibernate 가 JDBC 로 보낸 문장(값 바인딩 전)이다. 4절의 `EXPLAIN` 은 이 문장의 `?` 에 값을 넣은 것이다.

## 4. 실행 계획 — MySQL 8.4.13 (docker)
대상은 3-2 의 앱 SQL 에서 `?` 만 값으로 바꾼 문장이다.
```powershell
docker compose exec mysql mysql -uroot -pmall1234 mall -e "EXPLAIN UPDATE product p1_0 SET stock=(p1_0.stock-1) WHERE p1_0.id=1 AND p1_0.stock>=1\G" | Out-File -Encoding utf8 docs\evidence\mysql-explain.txt
docker compose exec mysql mysql -uroot -pmall1234 mall -e "EXPLAIN UPDATE point_account pa1_0 SET balance=(pa1_0.balance-1000) WHERE pa1_0.member_id=1 AND pa1_0.balance>=1000\G" | Out-File -Encoding utf8 -Append docs\evidence\mysql-explain.txt
docker compose exec mysql mysql -uroot -pmall1234 mall -e "EXPLAIN UPDATE orders o1_0 SET status='FAILED' WHERE o1_0.id=1 AND o1_0.status='PENDING'\G" | Out-File -Encoding utf8 -Append docs\evidence\mysql-explain.txt
type docs\evidence\mysql-explain.txt
```
기대: PK 로 1행만 접근. `type: ALL`(풀스캔)이면 문제이므로 그대로 기록한다.

실제 출력 (2026-12-18 19:40, MySQL 8.4.13, 원문은 `docs/evidence/mysql-explain.txt`). 세 문장에서 핵심 컬럼만 옮겼다.

| 대상 | table | type | key | ref | rows | Extra |
|---|---|---|---|---|---|---|
| 재고 차감 `update product ... where id=? and stock>=?` | p1_0 | range | PRIMARY | const | 1 | Using where |
| 포인트 차감 `update point_account ... where member_id=? and balance>=?` | pa1_0 | range | PRIMARY | const | 1 | Using where |
| 주문 상태 전이 `update orders ... where id=? and status=?` | o1_0 | range | PRIMARY | const | 1 | Using where |

읽은 것
- 세 문장 모두 `key=PRIMARY`, `rows=1`이다. 풀스캔(`type: ALL`)은 없었다. 즉 조건부 UPDATE 가 PK 로 한 행만 찾아가므로, 락을 거는 범위도 그 한 행으로 좁혀진다고 볼 수 있다(락 자체는 5절에서 따로 본다).
- `type` 이 `const` 가 아니라 `range` 로 나왔다. 이 값이 UPDATE 의 EXPLAIN 표기 방식 때문인지는 확인하지 않았다. 판단 근거는 `key`, `rows` 로 한정한다.
- `orders` 는 후보 키에 `idx_orders_status_created` 가 있었지만 옵티마이저가 `PRIMARY` 를 골랐다. `status` 조건은 PK 로 찾은 행에 대한 필터(`Using where`)로 적용된다.
- `stock>=?`, `balance>=?`, `status=?` 는 인덱스 조건이 아니라 `Using where` 필터다. 한 행을 잠근 뒤 조건을 확인하고, 안 맞으면 갱신 행 수가 0 이 된다. 앱이 이 갱신 행 수로 실패를 판단한다.

한계
- 테이블에 행이 몇 개 없는 상태에서 돌렸다. 데이터가 많아졌을 때도 같은 계획이 나온다는 확인은 아니다. PK 조건이라 달라질 가능성은 낮지만 측정하지는 않았다.
- `EXPLAIN` 은 예상 계획이다. 실제 실행 시간이나 락 대기는 보여 주지 않는다.
- 실행한 SQL 은 앱 SQL 의 `?` 에 값을 넣은 것이다. 앱이 보낸 문장 자체를 캡처한 것은 아니다.
- 실행 당시 `product` 에는 id=1 인 행이 없었다(id 5, 6 만 존재). 존재하지 않는 id 로 한 `EXPLAIN` 이라 실제 행을 읽은 결과는 아니고, 옵티마이저가 고른 접근 방식(`key`, `ref`)만 근거로 쓴다.

## 5. 락 대기 직접 보기 — 세션 2개 (MySQL 8.4.13, 2026-12-18 20:10)
터미널 2개에서 각각 `docker compose exec mysql mysql -uroot -pmall1234 mall` 로 접속했다. 대상은 재고가 남아 있던 `product` id=5 (재고 5)다.
처음에는 id=1 로 시도했지만 그 행이 없어서 두 세션 모두 `Rows matched: 0` 으로 바로 끝났고, 락 대기는 일어나지 않았다. 행이 있는 id=5 로 다시 했다.

| 순서 | 세션 A | 세션 B |
|---|---|---|
| 1 | `BEGIN; UPDATE product SET stock = stock - 1 WHERE id = 5 AND stock >= 1;` → 1 row affected | |
| 2 | (커밋하지 않고 대기) | 같은 `UPDATE ... WHERE id = 5 ...` → **멈춤** |
| 3 | `COMMIT;` | 풀리면서 1 row affected, **35.11 sec** |

관찰 결과
- B 의 UPDATE 는 A 가 커밋할 때까지 기다렸고, 완료까지 35.11초가 걸렸다. 같은 행의 락을 A 가 쥐고 있는 동안 B 는 줄을 서 있었던 것이다.
- A 가 커밋한 뒤 B 는 `Rows matched: 1  Changed: 1` 로 정상 실행됐다. 에러(`Lock wait timeout exceeded`)는 나지 않았다.
- 35.11초는 내가 A 를 열어 둔 시간이다. 앱에서의 대기 시간이 아니다. 앱의 트랜잭션은 짧아서(재고·포인트 차감 후 바로 커밋) 실제 대기는 훨씬 짧을 것으로 예상하지만, 이 실험에서 측정한 값은 아니다.
- 이 실험은 락 대기 동작만 보여 준다. 두 요청이 순서대로 처리됐을 때 재고가 정확히 줄어드는지는 `concurrency-stock-safe` 증거가 다룬다.
- 캡처: `docs/evidence/` 의 락 대기 스크린샷(좌: 세션 A, 우: 세션 B).
![MySQL 락 대기 실험: 왼쪽 세션 A, 오른쪽 세션 B](evidence/mysql-lock-wait.png)

> 캡처 읽는 법: 왼쪽은 세션 A(트랜잭션을 열어 id=5 를 수정하고 커밋하지 않은 채 잡고 있음), 오른쪽은 세션 B 입니다. 오른쪽 위의 `id = 1` 은 행이 없어 `Rows matched: 0` 으로 끝난 실패한 첫 시도이고(그 아래 `Rows matched ->` 는 입력 실수를 `\c` 로 취소한 것), 그 아래 `id = 5` 가 본 실험입니다. B 의 `35.11 sec` 은 A 가 커밋할 때까지 기다린 시간이며 일부러 열어 둔 시간입니다. 앱 응답 시간이 아닙니다. 캡처에는 시각이 없어서, B 가 A 의 커밋을 기다렸다는 것은 실행 순서와 대기 시간으로 본 관찰입니다.
## 6. 한계
- H2 와 MySQL(InnoDB)은 격리 수준·락 동작이 다를 수 있다. 3절은 H2, 4~5절은 MySQL 기준임을 구분해서 쓴다.
- `UPDATE` 한 행에 요청이 몰리는 핫로우는 직렬화되므로 처리량이 제한된다 (`design.md` 4절).
