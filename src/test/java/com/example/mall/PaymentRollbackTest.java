package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.mall.domain.LedgerType;
import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.domain.Product;
import com.example.mall.pg.MockPaymentGateway;
import com.example.mall.web.OrderResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;


class PaymentRollbackTest extends IntegrationTestBase {

    @Test
    @DisplayName("PG 거절: 주문 FAILED, 재고·포인트 복구, 원장에 USE→REFUND 가 남는다")
    void pgDeclined_restoresEverything() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);

        OrderResponse r = orderService.placeOrder(request(member, 1_000, "tok_decline", p, 2), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.FAILED);
        assertThat(r.failReason()).startsWith("PG_DECLINED");
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
        assertThat(ledgers.findByMemberIdOrderByIdAsc(member)).extracting("type")
                .containsExactly(LedgerType.CHARGE, LedgerType.USE, LedgerType.REFUND);
        assertThat(payments.findAll()).singleElement()
                .satisfies(pay -> assertThat(pay.getStatus()).isEqualTo(PaymentStatus.DECLINED));
        assertThat(balanceFromLedger(member)).isEqualTo(balance(member));

        Evidence.write("rollback-pg-declined", List.of(
                "scenario=PG 거절(tok_decline), 포인트 1000 + PG 1000",
                "orderStatus=" + r.status() + " reason=" + r.failReason(),
                "stockAfter=" + stock(p.getId()) + " (기대 5)",
                "balanceAfter=" + balance(member) + " (기대 1000)",
                "ledgerTypes=" + ledgers.findByMemberIdOrderByIdAsc(member).stream().map(l -> l.getType().name()).toList()));
    }

    @Test
    @DisplayName("PG 전액 결제 거절: 포인트를 쓰지 않은 주문도 재고만 정확히 복구된다")
    void pgOnlyDeclined_restoresStock() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(0);

        OrderResponse r = orderService.placeOrder(request(member, 0, "tok_decline", p, 3), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.FAILED);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(ledgers.count()).isZero();
    }

    @Test
    @DisplayName("PG 응답 유실(타임아웃): PG 쪽 승인을 취소(망취소)하고 보상한다")
    void pgTimeout_cancelsPgApprovalAndCompensates() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);

        OrderResponse r = orderService.placeOrder(request(member, 1_000, "tok_timeout", p, 2), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.FAILED);
        assertThat(r.failReason()).isEqualTo("PG_TIMEOUT");
        
        assertThat(gateway.stateOf(r.orderNo())).contains(MockPaymentGateway.State.CANCELED);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);

        List<String> lines = new ArrayList<>();
        lines.add("scenario=PG 응답 유실(tok_timeout) — PG 에는 승인이 남은 상태에서 타임아웃");
        lines.add("orderStatus=" + r.status() + " reason=" + r.failReason());
        lines.add("pgStateAfter=" + gateway.stateOf(r.orderNo()).orElse(null) + " (기대 CANCELED)");
        lines.add("stockAfter=" + stock(p.getId()) + " (기대 5)");
        lines.add("balanceAfter=" + balance(member) + " (기대 1000)");
        Evidence.write("rollback-pg-timeout", lines);
    }

    @Test
    @DisplayName("보상은 여러 번 실행돼도 한 번만 반영된다 (이중 환불 방지)")
    void compensate_isIdempotent() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        OrderResponse r = orderService.placeOrder(request(member, 1_000, "tok_decline", p, 2), "k-1");
        assertThat(r.status()).isEqualTo(OrderStatus.FAILED);   
        Long orderId = orders.findByOrderNo(r.orderNo()).orElseThrow().getId();

        orderTxService.compensate(orderId, "RETRY", null, null);
        orderTxService.compensate(orderId, "RETRY", null, null);

        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
        assertThat(countLedger(member, LedgerType.REFUND)).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 PAID 인 주문에는 보상이 적용되지 않는다")
    void compensate_doesNotTouchPaidOrder() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        OrderResponse r = orderService.placeOrder(request(member, 1_000, null, p, 1), "k-1");
        Long orderId = orders.findByOrderNo(r.orderNo()).orElseThrow().getId();

        orderTxService.compensate(orderId, "SHOULD_NOOP", null, null);

        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(stock(p.getId())).isEqualTo(4);
        assertThat(balance(member)).isZero();
    }
}