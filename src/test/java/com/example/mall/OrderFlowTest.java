package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.mall.domain.LedgerType;
import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.domain.Product;
import com.example.mall.pg.MockPaymentGateway;
import com.example.mall.service.MallException;
import com.example.mall.web.OrderResponse;
import com.example.mall.web.PlaceOrderRequest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderFlowTest extends IntegrationTestBase {

    @Test
    @DisplayName("포인트 전액 결제: 재고와 포인트가 차감되고 PG 는 호출되지 않는다")
    void pointOnlyOrder() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(5_000);

        OrderResponse r = orderService.placeOrder(request(member, 2_000, null, p, 2), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.PAID);
        assertThat(r.pgAmount()).isZero();
        assertThat(stock(p.getId())).isEqualTo(3);
        assertThat(balance(member)).isEqualTo(3_000);
        assertThat(payments.count()).isZero();
        assertThat(balanceFromLedger(member)).isEqualTo(balance(member));
    }

    @Test
    @DisplayName("혼합결제: 포인트 + PG 승인, 결제 기록이 APPROVED 로 남는다")
    void mixedPayment() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);

        OrderResponse r = orderService.placeOrder(request(member, 1_000, "tok_success", p, 3), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.PAID);
        assertThat(r.totalAmount()).isEqualTo(3_000);
        assertThat(r.pgAmount()).isEqualTo(2_000);
        assertThat(balance(member)).isZero();
        assertThat(payments.findAll()).singleElement()
                .satisfies(pay -> assertThat(pay.getStatus()).isEqualTo(PaymentStatus.APPROVED));
        assertThat(gateway.stateOf(r.orderNo())).contains(MockPaymentGateway.State.APPROVED);
    }

    @Test
    @DisplayName("포인트 부족: 먼저 차감한 재고까지 롤백되고 주문 행도 남지 않는다")
    void insufficientPoint_rollsBackStockAndOrder() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(500);

        assertThatThrownBy(() -> orderService.placeOrder(request(member, 1_000, "tok_success", p, 1), "k-1"))
                .isInstanceOfSatisfying(MallException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INSUFFICIENT_POINT"));

        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(500);
        assertThat(orders.count()).isZero();
        assertThat(orderItems.count()).isZero();
    }

    @Test
    @DisplayName("여러 상품 중 하나가 품절: 앞서 차감한 상품 재고도 롤백된다 (원자성)")
    void multiItem_oneOutOfStock_rollsBackAll() {
        Product a = newProduct(1_000, 5);   
        Product b = newProduct(1_000, 0);
        Long member = newMember(10_000);

        PlaceOrderRequest req = new PlaceOrderRequest(member,
                List.of(new PlaceOrderRequest.Item(a.getId(), 2), new PlaceOrderRequest.Item(b.getId(), 1)),
                3_000, null);

        assertThatThrownBy(() -> orderService.placeOrder(req, "k-1"))
                .isInstanceOfSatisfying(MallException.class,
                        e -> assertThat(e.getCode()).isEqualTo("OUT_OF_STOCK"));

        assertThat(stock(a.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(10_000);
        assertThat(orders.count()).isZero();
        assertThat(countLedger(member, LedgerType.USE)).isZero();
    }

    @Test
    @DisplayName("PG 결제 수단 없이 포인트로 모자란 금액이 남으면 400")
    void paymentTokenRequired() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(500);

        assertThatThrownBy(() -> orderService.placeOrder(request(member, 500, null, p, 1), "k-1"))
                .isInstanceOfSatisfying(MallException.class,
                        e -> assertThat(e.getCode()).isEqualTo("PAYMENT_TOKEN_REQUIRED"));
        assertThat(stock(p.getId())).isEqualTo(5);
    }
}
