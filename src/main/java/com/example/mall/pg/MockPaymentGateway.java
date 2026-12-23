package com.example.mall.pg;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 테스트용 모의 PG. paymentToken 으로 시나리오를 고른다.
 * <ul>
 *   <li>tok_success : 승인</li>
 *   <li>tok_decline : 거절 (PgDeclinedException)</li>
 *   <li>tok_timeout : PG 쪽은 승인했지만 응답이 유실됨 (PgTimeoutException) → 취소하지 않으면 "유령 승인"이 남는다</li>
 *   <li>그 외 : 유효하지 않은 토큰으로 거절</li>
 * </ul>
 * 실제 PG 연동이 아니라 "연동 경계와 실패 처리 로직"을 검증하기 위한 대역이다.
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    public enum State {
        APPROVED, CANCELED
    }

    private final Map<String, State> transactions = new ConcurrentHashMap<>();
    private final long latencyMs;

    public MockPaymentGateway(@Value("${mall.mock-pg-latency-ms:0}") long latencyMs) {
        this.latencyMs = latencyMs;
    }

    @Override
    public PgApproval approve(PgRequest request) {
        sleepQuietly();
        String token = request.paymentToken() == null ? "" : request.paymentToken();
        switch (token) {
            case "tok_success":
                transactions.put(request.orderNo(), State.APPROVED);
                return new PgApproval("MOCK-" + UUID.randomUUID(), request.amount());
            case "tok_timeout":
                transactions.put(request.orderNo(), State.APPROVED);   // PG 에는 승인이 남았는데
                throw new PgTimeoutException("응답 유실 (모의)");           // 우리는 모른다
            case "tok_decline":
                throw new PgDeclinedException("CARD_DECLINED");
            default:
                throw new PgDeclinedException("INVALID_TOKEN");
        }
    }

    @Override
    public void cancel(String orderNo) {
        transactions.computeIfPresent(orderNo, (k, v) -> State.CANCELED);
    }

    @Override
    public PgState inquire(String orderNo) {
        State state = transactions.get(orderNo);
        if (state == null) {
            return PgState.NOT_FOUND;
        }
        return state == State.APPROVED ? PgState.APPROVED : PgState.CANCELED;
    }

    /** 테스트 검증용: PG 쪽에 남은 상태 */
    public Optional<State> stateOf(String orderNo) {
        return Optional.ofNullable(transactions.get(orderNo));
    }

    public void reset() {
        transactions.clear();
    }

    private void sleepQuietly() {
        if (latencyMs <= 0) {
            return;
        }
        try {
            Thread.sleep(latencyMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
