package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.domain.Product;
import com.example.mall.pg.MockPaymentGateway;
import com.example.mall.service.OrderTxService;
import com.example.mall.web.OrderResponse;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;


class ConfirmFailureTest extends IntegrationTestBase {

    @MockitoSpyBean
    OrderTxService txSpy;

    @Test
    @DisplayName("승인 후 확정 실패: PG 승인을 취소하고 재고·포인트를 복구한다")
    void confirmFails_afterPgApproval() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(1_000);
        doThrow(new IllegalStateException("simulated DB failure")).when(txSpy).confirmPaid(any(), any());

        OrderResponse r = orderService.placeOrder(request(member, 1_000, "tok_success", p, 2), "k-1");

        assertThat(r.status()).isEqualTo(OrderStatus.FAILED);
        assertThat(r.failReason()).isEqualTo("CONFIRM_FAILED");
        assertThat(gateway.stateOf(r.orderNo())).contains(MockPaymentGateway.State.CANCELED);
        assertThat(stock(p.getId())).isEqualTo(5);
        assertThat(balance(member)).isEqualTo(1_000);
        assertThat(payments.findAll()).singleElement()
                .satisfies(pay -> assertThat(pay.getStatus()).isEqualTo(PaymentStatus.CANCELED));

        Evidence.write("rollback-confirm-failure", List.of(
                "scenario=PG 승인 성공 후 주문 확정(Tx2) 실패 주입",
                "orderStatus=" + r.status() + " reason=" + r.failReason(),
                "pgStateAfter=" + gateway.stateOf(r.orderNo()).orElse(null) + " (기대 CANCELED)",
                "stockAfter=" + stock(p.getId()) + " (기대 5)",
                "balanceAfter=" + balance(member) + " (기대 1000)"));
    }
}
