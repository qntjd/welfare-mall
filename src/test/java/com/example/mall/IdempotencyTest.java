package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.mall.domain.LedgerType;
import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Product;
import com.example.mall.service.MallException;
import com.example.mall.web.OrderResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IdempotencyTest extends IntegrationTestBase {

    @Test
    @DisplayName("같은 키로 두 번 요청하면 주문은 1건, 포인트는 한 번만 차감된다")
    void sequentialRetry() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(5_000);

        OrderResponse first = orderService.placeOrder(request(member, 1_000, null, p, 1), "same-key");
        OrderResponse retry = orderService.placeOrder(request(member, 1_000, null, p, 1), "same-key");

        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.orderNo()).isEqualTo(first.orderNo());
        assertThat(orders.count()).isEqualTo(1);
        assertThat(balance(member)).isEqualTo(4_000);
        assertThat(stock(p.getId())).isEqualTo(4);
    }

    @Test
    @DisplayName("같은 키로 다른 내용을 보내면 422 (키 오용)")
    void sameKeyDifferentPayload() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(5_000);

        orderService.placeOrder(request(member, 1_000, null, p, 1), "same-key");

        assertThatThrownBy(() -> orderService.placeOrder(request(member, 2_000, null, p, 2), "same-key"))
                .isInstanceOfSatisfying(MallException.class,
                        e -> assertThat(e.getCode()).isEqualTo("IDEMPOTENCY_KEY_REUSED"));
        assertThat(orders.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 키로 20개 요청이 동시에 와도 주문 1건, 포인트 1회 차감")
    void concurrentSameKey() {
        Product p = newProduct(1_000, 100);
        Long member = newMember(10_000);
        int threads = 20;

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(threads, i -> {
            try {
                return orderService.placeOrder(request(member, 1_000, null, p, 1), "dup-key").orderNo();
            } catch (RuntimeException e) {
                return "ERROR:" + e.getClass().getSimpleName() + ":" + e.getMessage();
            }
        });

        Set<String> distinct = result.values().stream().collect(Collectors.toSet());
        List<String> lines = new ArrayList<>();
        lines.add("scenario=같은 Idempotency-Key 동시 " + threads + "요청");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("distinctResponses=" + distinct);
        lines.add("ordersInDb=" + orders.count());
        lines.add("balanceAfter=" + balance(member) + " (기대 9000)");
        lines.add("ledgerUseCount=" + countLedger(member, LedgerType.USE) + " (기대 1)");
        lines.add("stockAfter=" + stock(p.getId()) + " (기대 99)");
        Evidence.write("idempotency-concurrent", lines);

        assertThat(distinct).hasSize(1).noneMatch(s -> s.startsWith("ERROR"));
        assertThat(orders.count()).isEqualTo(1);
        assertThat(orders.findAll().get(0).getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(balance(member)).isEqualTo(9_000);
        assertThat(countLedger(member, LedgerType.USE)).isEqualTo(1);
        assertThat(stock(p.getId())).isEqualTo(99);
    }
}
