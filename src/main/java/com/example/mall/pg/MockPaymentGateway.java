package com.example.mall.pg;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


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
