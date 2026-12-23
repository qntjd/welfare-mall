package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.example.mall.domain.LedgerType;
import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.domain.Product;
import com.example.mall.pg.MockPaymentGateway;
import com.example.mall.pg.PgRequest;
import com.example.mall.service.PendingOrderRecoveryService;
import com.example.mall.service.PendingOrderRecoveryService.Result;
import com.example.mall.web.PlaceOrderRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 오래 PENDING 으로 남은 주문의 복구(대사) 배치.
 * PENDING 은 Tx1(reserve)만 호출해서 "Tx1 커밋 뒤 프로세스가 죽은 상황"을 만들고,
 * PG 승인은 모의 PG 를 직접 호출해서 "승인 뒤 확정 전에 죽은 상황"을 만든다.
 */
class PendingRecoveryTest extends IntegrationTestBase {

    @Autowired
    PendingOrderRecoveryService recovery;

    @MockitoSpyBean
    MockPaymentGateway gatewaySpy;

    /** 지금 만든 모든 PENDING 이 "오래된" 것으로 보이도록 기준 시각을 미래로 잡는다. */
    private static Instant allStale() {
        return Instant.now().plusSeconds(60);
    }

    /** Tx1 만 실행: 재고·포인트가 확보된 PENDING 주문이 남는다. */
    private Orders stuckAfterReserve(Long member, Product product, long usePoint, int quantity, String key) {
        PlaceOrderRequest req = request(member, usePoint, "tok_success", product, quantity);
        return orderTxService.reserve(req, key, req.fingerprint()).order();
    }

    /** PG 에는 승인이 남았는데 우리 DB 는 모르는 상태를 만든다. */
    private void approveAtPg(Orders order) {
        gateway.approve(new PgRequest(order.getOrderNo(), order.getPgAmount(), "tok_success"));
    }

    @Test
    @DisplayName("Tx1 직후 중단된 주문(PG 기록 없음): FAILED 로 정리하고 재고·포인트를 복구한다")
    void stuckAfterTx1_isCompensated() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        Orders order = stuckAfterReserve(member, p, 1_000, 2, "k-1");   // 총 2000 = 포인트 1000 + PG 1000
        assertThat(stock(p.getId())).isEqualTo(3);
        assertThat(balance(member)).isZero();

        Result result = recovery.recoverStale(allStale());

        assertThat(result.scanned()).isEqualTo(1);
        assertThat(result.recovered()).isEqualTo(1);
        assertThat(result.pgCanceled()).isZero();
        Orders after = orders.findById(order.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(after.getFailReason()).isEqualTo(PendingOrderRecoveryService.REASON);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
        assertThat(ledgers.findByMemberIdOrderByIdAsc(member)).extracting("type")
                .containsExactly(LedgerType.CHARGE, LedgerType.USE, LedgerType.REFUND);
        assertThat(payments.findAll()).isEmpty();   // PG 기록이 없으므로 결제 기록도 남기지 않는다
    }

    @Test
    @DisplayName("PG 승인 뒤 확정 전에 중단된 주문: PG 승인을 취소하고 보상한다 (유령 승인 제거)")
    void stuckAfterPgApproval_cancelsPgAndCompensates() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        Orders order = stuckAfterReserve(member, p, 1_000, 2, "k-1");
        approveAtPg(order);
        assertThat(gateway.stateOf(order.getOrderNo())).contains(MockPaymentGateway.State.APPROVED);

        Result result = recovery.recoverStale(allStale());

        assertThat(result.recovered()).isEqualTo(1);
        assertThat(result.pgCanceled()).isEqualTo(1);
        assertThat(gateway.stateOf(order.getOrderNo())).contains(MockPaymentGateway.State.CANCELED);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
        assertThat(payments.findAll()).singleElement()
                .satisfies(pay -> assertThat(pay.getStatus()).isEqualTo(PaymentStatus.CANCELED));
    }

    @Test
    @DisplayName("PG 취소가 실패하면 주문은 PENDING 으로 남고, 다음 실행에서 정리된다")
    void pgCancelFailure_staysPending_thenRecoveredOnRetry() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        Orders order = stuckAfterReserve(member, p, 1_000, 2, "k-1");
        approveAtPg(order);
        doThrow(new IllegalStateException("PG down")).doCallRealMethod().when(gatewaySpy).cancel(any());

        Result first = recovery.recoverStale(allStale());

        assertThat(first.failed()).isEqualTo(1);
        assertThat(first.recovered()).isZero();
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(stock(p.getId())).isEqualTo(3);                       // 아직 복구되지 않았다
        assertThat(gateway.stateOf(order.getOrderNo())).contains(MockPaymentGateway.State.APPROVED);

        Result second = recovery.recoverStale(allStale());

        assertThat(second.recovered()).isEqualTo(1);
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(gateway.stateOf(order.getOrderNo())).contains(MockPaymentGateway.State.CANCELED);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
    }

    @Test
    @DisplayName("포인트 전액 결제로 남은 PENDING: PG 를 조회하지 않고 보상한다")
    void pointOnlyPending_doesNotCallPg() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(2_000);
        Orders order = stuckAfterReserve(member, p, 2_000, 2, "k-1");   // PG 금액 0
        assertThat(order.getPgAmount()).isZero();

        Result result = recovery.recoverStale(allStale());

        assertThat(result.recovered()).isEqualTo(1);
        verify(gatewaySpy, never()).inquire(any());
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(2_000);
    }

    @Test
    @DisplayName("기준 시각보다 새로운 PENDING 은 건드리지 않는다 (처리 중인 정상 요청 보호)")
    void freshPending_isNotTouched() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        Orders order = stuckAfterReserve(member, p, 1_000, 2, "k-1");

        Result result = recovery.recoverStale(Instant.now().minusSeconds(600));

        assertThat(result.scanned()).isZero();
        assertThat(orders.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(stock(p.getId())).isEqualTo(3);
    }

    @Test
    @DisplayName("두 번 실행해도 한 번만 복구된다 (재고 이중 증가·이중 환불 없음)")
    void runningTwice_recoversOnlyOnce() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        stuckAfterReserve(member, p, 1_000, 2, "k-1");

        Result first = recovery.recoverStale(allStale());
        Result second = recovery.recoverStale(allStale());

        assertThat(first.recovered()).isEqualTo(1);
        assertThat(second.scanned()).isZero();
        assertThat(stock(p.getId())).isEqualTo(5);                      // 7 이 아니다
        assertThat(balance(member)).isEqualTo(1_000);                   // 2000 이 아니다
        assertThat(countLedger(member, LedgerType.REFUND)).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 PAID/FAILED 인 주문은 건드리지 않는다 (PG 승인도 그대로)")
    void finishedOrders_areNotTouched() {
        Product p = newProduct(1_000, 10);
        Long member = newMember(0);
        var paid = orderService.placeOrder(request(member, 0, "tok_success", p, 1), "k-paid");
        var declined = orderService.placeOrder(request(member, 0, "tok_decline", p, 1), "k-declined");
        assertThat(paid.status()).isEqualTo(OrderStatus.PAID);
        assertThat(declined.status()).isEqualTo(OrderStatus.FAILED);

        Result result = recovery.recoverStale(allStale());

        assertThat(result.scanned()).isZero();
        assertThat(orders.findByOrderNo(paid.orderNo()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(gateway.stateOf(paid.orderNo())).contains(MockPaymentGateway.State.APPROVED);
        assertThat(stock(p.getId())).isEqualTo(9);                      // PAID 1건분만 차감
    }

    @Test
    @DisplayName("복구 배치 4개가 동시에 돌아도 주문당 한 번만 복구된다")
    void concurrentRecoveryRuns_recoverEachOrderOnce() {
        int n = 20;
        Product p = newProduct(2_000, 100);
        List<Long> members = new ArrayList<>();
        List<Orders> stuck = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Long member = newMember(1_000);
            members.add(member);
            Orders order = stuckAfterReserve(member, p, 1_000, 1, "k-" + i);   // 총 2000 = 포인트 1000 + PG 1000
            if (i % 2 == 0) {
                approveAtPg(order);   // 절반은 PG 에 승인이 남아 있다
            }
            stuck.add(order);
        }
        assertThat(stock(p.getId())).isEqualTo(100 - n);

        var run = ConcurrentRunner.run(4, i -> recovery.recoverStale(allStale()));

        // 모든 주문이 FAILED, 재고·포인트는 정확히 한 번씩만 복구
        assertThat(orders.findAll()).allSatisfy(o -> {
            assertThat(o.getStatus()).isEqualTo(OrderStatus.FAILED);
            assertThat(o.getFailReason()).isEqualTo(PendingOrderRecoveryService.REASON);
        });
        assertThat(stock(p.getId())).isEqualTo(100);
        for (Long member : members) {
            assertThat(balance(member)).isEqualTo(1_000);
            assertThat(countLedger(member, LedgerType.REFUND)).isEqualTo(1);
            assertThat(balanceFromLedger(member)).isEqualTo(balance(member));
        }
        long refunds = ledgers.findAll().stream().filter(l -> l.getType() == LedgerType.REFUND).count();
        assertThat(refunds).isEqualTo(n);
        // PG: 승인이 있던 주문(짝수)은 취소됐고, 없던 주문(홀수)은 PG 기록이 없다
        long pgCanceled = 0;
        for (int i = 0; i < n; i++) {
            var state = gateway.stateOf(stuck.get(i).getOrderNo());
            if (i % 2 == 0) {
                assertThat(state).contains(MockPaymentGateway.State.CANCELED);
                pgCanceled++;
            } else {
                assertThat(state).isEmpty();
            }
        }
        assertThat(payments.count()).isEqualTo(n / 2);   // 취소 기록은 승인이 있던 주문에만
        assertThat(orders.countByStatus(OrderStatus.PENDING)).isZero();

        Evidence.write("recovery-pending-concurrent", List.of(
                "scenario=오래된 PENDING 20건(절반은 PG 승인 잔존)을 복구 배치 4개가 동시에 실행",
                "elapsedMs=" + run.elapsedMs(),
                "ordersFailed=" + orders.countByStatus(OrderStatus.FAILED) + " (기대 20)",
                "ordersPending=" + orders.countByStatus(OrderStatus.PENDING) + " (기대 0)",
                "stockAfter=" + stock(p.getId()) + " (기대 100)",
                "refundLedgerRows=" + refunds + " (기대 20)",
                "pgCanceled=" + pgCanceled + " (기대 10)",
                "paymentRows=" + payments.count() + " (기대 10)"));
    }
}
