package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.mall.domain.PointAccount;
import com.example.mall.domain.Product;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;


@Tag("baseline")
@SpringBootTest(properties = {"mall.concurrency-mode=NAIVE", "mall.naive-delay-ms=3"})
class ConcurrencyBaselineTest extends IntegrationTestBase {

    @Test
    @DisplayName("[개선 전] 재고 10개에 50명 동시 주문")
    void stock_naive() {
        int buyers = 50;
        int stock = 10;
        Product p = newProduct(1_000, stock);
        List<Long> members = IntStream.range(0, buyers).mapToObj(i -> newMember(10_000)).toList();

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(buyers,
                i -> attempt(request(members.get(i), 1_000, null, p, 1), "key-" + i));

        long paid = count(result.values(), "PAID");
        long totalBalance = accounts.findAll().stream().mapToLong(PointAccount::getBalance).sum();
        long expectedBalance = buyers * 10_000L - paid * 1_000L;

        List<String> lines = new ArrayList<>();
        lines.add("mode=NAIVE (락 없음, 읽기-검사-쓰기), naiveDelayMs=3");
        lines.add("scenario=재고 " + stock + "개, " + buyers + "명 동시 주문");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("PAID=" + paid + " (정상이라면 " + stock + ")  → 초과 판매 " + Math.max(0, paid - stock) + "건");
        lines.add("stockAfter=" + stock(p.getId()) + " (성공 건수 기준 정상값 " + Math.max(0, stock - paid) + ")");
        lines.add("resultBreakdown=" + result.values().stream()
                .collect(java.util.stream.Collectors.groupingBy(s -> s, java.util.stream.Collectors.counting())));
        lines.add("totalBalance=" + totalBalance + " (성공 건수 기준 정상값 " + expectedBalance + ")");
        Evidence.write("baseline-stock-naive", lines);

        assertThat(result.values()).hasSize(buyers);   
    }

    @Test
    @DisplayName("[개선 전] 포인트 10,000 보유자가 1,000짜리 20건 동시 주문")
    void points_naive() {
        int attempts = 20;
        long initial = 10_000;
        Product p = newProduct(1_000, 100);
        Long member = newMember(initial);

        ConcurrentRunner.Result<String> result = ConcurrentRunner.run(attempts,
                i -> attempt(request(member, 1_000, null, p, 1), "key-" + i));

        long paid = count(result.values(), "PAID");
        long expectedBalance = initial - paid * 1_000L;

        List<String> lines = new ArrayList<>();
        lines.add("mode=NAIVE (락 없음, 읽기-검사-쓰기), naiveDelayMs=3");
        lines.add("scenario=포인트 " + initial + ", 1000짜리 " + attempts + "건 동시 주문");
        lines.add("elapsedMs=" + result.elapsedMs());
        lines.add("PAID=" + paid + " (정상이라면 10)");
        lines.add("balanceAfter=" + balance(member) + " (성공 건수 기준 정상값 " + expectedBalance + ")");
        lines.add("balanceFromLedger=" + balanceFromLedger(member) + " (원장 기준)");
        lines.add("lostUpdateAmount=" + (balance(member) - expectedBalance) + " (0보다 크면 차감이 사라진 금액)");
        Evidence.write("baseline-points-naive", lines);

        assertThat(result.values()).hasSize(attempts);
    }
}
