# 트러블슈팅 기록

> 문제가 생기면 **바로** 아래 템플릿으로 적습니다. 로그는 요약하지 않고 원문을 그대로 붙입니다.
> 실제로 겪지 않은 문제는 쓰지 않습니다. 아래 "확인할 항목"은 실행 전 가설이며, 겪으면 템플릿으로 승격합니다.

## 템플릿 (복사해서 사용)
```
### [번호] 제목 — YYYY-MM-DD
- 증상:
- 로그 원문:
- 가설 → 확인 결과(채택/배제):
- 원인:
- 조치(커밋/PR 링크):
- 결과(전/후 수치, 환경):
- 한계:
- 캡처/링크:
- 배운 점:
```

## 확인할 항목 (실행 후 채움)
1. H2 에서 조건부 UPDATE 가 락 대기 후 조건을 **재평가**하는가 → `ConcurrencyTest` 가 통과하면 확인, 실패하면 원인 분석 후 기록
2. 같은 멱등키 동시 요청에서 후행 요청이 `DataIntegrityViolationException` 으로 걸러지는가 (H2 vs MySQL 동작 차이)
3. `@MockitoSpyBean` 이 `@Transactional` 프록시 빈에서 `confirmPaid` 주입 실패를 정상 재현하는가
4. `LOCK_TIMEOUT` / 커넥션 풀(30) 대비 동시 50건에서 타임아웃이 나는가

## 기록

### [1] compensate_isIdempotent 실패 — 2026-12-18
- 증상: 첫 실행에서 19개 중 18개 통과, 1개 실패
- 로그 원문:
  ```
  PaymentRollbackTest > 보상은 여러 번 실행돼도 한 번만 반영된다 (이중 환불 방지) FAILED
      org.opentest4j.AssertionFailedError:
      expected: 5
       but was: 4
          at app//com.example.mall.PaymentRollbackTest.compensate_isIdempotent(PaymentRollbackTest.java:93)
  19 tests completed, 1 failed
  ```
- 가설 → 확인 결과:
  - (가설 A) 보상이 재고를 복구하지 못한다 → **배제**: 같은 보상 경로를 쓰는 `pgDeclined_restoresEverything` 등 PG 실패 테스트가 모두 통과
  - (가설 B) 주문이 FAILED 가 아니라 PAID 였다 → **채택**: 테스트 요청이 수량 1 × 1,000원 = 총 1,000원, 사용 포인트 1,000 → PG 금액 0. PG 를 호출하지 않으므로 `tok_decline` 이 무시되고 주문이 PAID(재고 4)가 됨
- 원인: 구현이 아니라 **테스트 데이터 오류**. PG 금액이 0이 되는 조합을 만들어 "거절된 주문" 전제가 성립하지 않았다.
- 조치: 수량을 2로 바꿔 PG 금액을 1,000으로 만들고, 보상 호출 전에 `status == FAILED` 전제를 단언하도록 추가
- 결과: 수정 후 `gradlew test --rerun-tasks` 에서 19개 전부 통과 (`BUILD SUCCESSFUL in 16s`), 2026-12-18 18:59 KST. 환경: Windows 11, Java 17.0.17, Gradle 8.14.3, H2 인메모리
- 한계: 같은 유형의 실수를 막으려면 "PG 금액 > 0" 을 테스트 헬퍼로 강제하는 편이 낫다 (미반영)
- 캡처/링크: build/reports/tests/test/index.html
- 배운 점: 실패 테스트가 항상 구현 버그는 아니다. 테스트 전제를 단언으로 먼저 고정하면 원인 파악이 빨라진다.