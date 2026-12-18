package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.PointAccount;
import com.example.mall.domain.Product;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;


class ConcurrencyTest extends IntegrationTestBase {

    @Test
    @DisplayName("재고 10개에 50명이 동시 주문: 정확히 10건만 성공, 재고는 음수가 되지 않는다")
    void stockIsNeverOversold() {
        int buyers = 50;
        int stock = 10;
        Product p = newProduct(1_000, stock);
        List<Long> members = IntStream.range(0, buyers).mapToObj(i -> newMember(10_000)).toList();

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(buyers,
                i -> attempt(request(members.get(i), 1_000, null, p, 1), "key-" + i));

        long paid = count(result.values(), "PAID");
        long soldOut = count(result.values(), "OUT_OF_STOCK");
        long totalBalance = accounts.findAll().stream().mapToLong(PointAccount::getBalance).sum();

        List<String> lines = new ArrayList<>();
        lines.add("scenario=재고 " + stock + "개, " + buyers + "명 동시 주문(각 1개, 포인트 1000)");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("PAID=" + paid + " (기대 " + stock + ")");
        lines.add("OUT_OF_STOCK=" + soldOut + " (기대 " + (buyers - stock) + ")");
        lines.add("other=" + (buyers - paid - soldOut));
        lines.add("stockAfter=" + stock(p.getId()) + " (기대 0)");
        lines.add("ordersPaidInDb=" + orders.countByStatus(OrderStatus.PAID));
        lines.add("totalBalance=" + totalBalance + " (기대 " + (buyers * 10_000L - stock * 1_000L) + ")");
        Evidence.write("concurrency-stock-safe", lines);

        assertThat(paid).isEqualTo(stock);
        assertThat(soldOut).isEqualTo(buyers - stock);
        assertThat(stock(p.getId())).isZero();
        assertThat(orders.countByStatus(OrderStatus.PAID)).isEqualTo(stock);
        assertThat(totalBalance).isEqualTo(buyers * 10_000L - stock * 1_000L);
        members.forEach(m -> assertThat(balanceFromLedger(m)).isEqualTo(balance(m)));
    }

    @Test
    @DisplayName("포인트 10,000 보유자가 1,000짜리 20건을 동시 주문(키 다름): 10건만 성공, 잔액은 음수가 되지 않는다")
    void pointsAreNeverOverspent() {
        int attempts = 20;
        long initial = 10_000;
        Product p = newProduct(1_000, 100);
        Long member = newMember(initial);

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(attempts,
                i -> attempt(request(member, 1_000, null, p, 1), "key-" + i));

        long paid = count(result.values(), "PAID");
        long insufficient = count(result.values(), "INSUFFICIENT_POINT");

        List<String> lines = new ArrayList<>();
        lines.add("scenario=포인트 " + initial + ", 1000짜리 " + attempts + "건 동시 주문(서로 다른 키)");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("PAID=" + paid + " (기대 10)");
        lines.add("INSUFFICIENT_POINT=" + insufficient + " (기대 10)");
        lines.add("balanceAfter=" + balance(member) + " (기대 0)");
        lines.add("balanceFromLedger=" + balanceFromLedger(member));
        lines.add("stockAfter=" + stock(p.getId()) + " (기대 90 — 포인트 부족으로 실패한 주문의 재고는 롤백)");
        Evidence.write("concurrency-points-safe", lines);

        assertThat(paid).isEqualTo(10);
        assertThat(insufficient).isEqualTo(10);
        assertThat(balance(member)).isZero();
        assertThat(balanceFromLedger(member)).isEqualTo(balance(member));
        assertThat(stock(p.getId())).isEqualTo(90);
    }

    @Test
    @DisplayName("성공/거절이 섞인 40건 동시 주문: 거절 건의 재고·포인트는 모두 복구되고 PENDING 은 남지 않는다")
    void mixedSuccessAndDecline_leavesNoResidue() {
        int n = 40;
        Product p = newProduct(2_000, 100);
        List<Long> members = IntStream.range(0, n).mapToObj(i -> newMember(1_000)).toList();

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(n, i -> {
            String token = (i % 2 == 0) ? "tok_success" : "tok_decline";
            return attempt(request(members.get(i), 1_000, token, p, 1), "key-" + i);
        });

        long paid = count(result.values(), "PAID");
        long failed = count(result.values(), "FAILED");
        long totalBalance = accounts.findAll().stream().mapToLong(PointAccount::getBalance).sum();

        List<String> lines = new ArrayList<>();
        lines.add("scenario=" + n + "건 동시 주문, 짝수=PG 승인 / 홀수=PG 거절 (포인트 1000 + PG 1000)");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("PAID=" + paid + " (기대 20), FAILED=" + failed + " (기대 20)");
        lines.add("stockAfter=" + stock(p.getId()) + " (기대 80)");
        lines.add("pendingOrders=" + orders.countByStatus(OrderStatus.PENDING) + " (기대 0)");
        lines.add("totalBalance=" + totalBalance + " (기대 " + (n / 2) * 1_000L + " — 거절 건 20명이 1000씩 환불받음)");
        Evidence.write("concurrency-mixed-safe", lines);

        assertThat(paid).isEqualTo(n / 2);
        assertThat(failed).isEqualTo(n / 2);
        assertThat(stock(p.getId())).isEqualTo(80);
        assertThat(orders.countByStatus(OrderStatus.PENDING)).isZero();
        assertThat(totalBalance).isEqualTo((n / 2) * 1_000L);
        members.forEach(m -> assertThat(balanceFromLedger(m)).isEqualTo(balance(m)));
    }
}
