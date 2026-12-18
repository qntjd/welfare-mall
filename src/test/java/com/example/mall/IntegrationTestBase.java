package com.example.mall;

import com.example.mall.domain.LedgerType;
import com.example.mall.domain.Member;
import com.example.mall.domain.PointLedger;
import com.example.mall.domain.Product;
import com.example.mall.pg.MockPaymentGateway;
import com.example.mall.repository.MemberRepository;
import com.example.mall.repository.OrderItemRepository;
import com.example.mall.repository.OrderRepository;
import com.example.mall.repository.PaymentRepository;
import com.example.mall.repository.PointAccountRepository;
import com.example.mall.repository.PointLedgerRepository;
import com.example.mall.repository.ProductRepository;
import com.example.mall.service.MallException;
import com.example.mall.service.OrderService;
import com.example.mall.service.OrderTxService;
import com.example.mall.service.PointService;
import com.example.mall.web.OrderResponse;
import com.example.mall.web.PlaceOrderRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
public abstract class IntegrationTestBase {

    @Autowired protected OrderService orderService;
    @Autowired protected OrderTxService orderTxService;
    @Autowired protected PointService pointService;
    @Autowired protected MemberRepository members;
    @Autowired protected ProductRepository products;
    @Autowired protected OrderRepository orders;
    @Autowired protected OrderItemRepository orderItems;
    @Autowired protected PointAccountRepository accounts;
    @Autowired protected PointLedgerRepository ledgers;
    @Autowired protected PaymentRepository payments;
    @Autowired protected MockPaymentGateway gateway;
    @Autowired protected JdbcTemplate jdbc;

    @BeforeEach
    void cleanDatabase() {
        for (String table : List.of("payment", "order_item", "point_ledger", "orders", "point_account", "product", "member")) {
            jdbc.update("delete from " + table);
        }
        gateway.reset();
    }

    protected Product newProduct(long price, int stock) {
        return products.save(new Product("상품", price, stock));
    }

    protected Long newMember(long points) {
        Member m = members.save(new Member("회원"));
        if (points > 0) {
            pointService.charge(m.getId(), points);
        }
        return m.getId();
    }

    protected PlaceOrderRequest request(Long memberId, long usePoint, String token, Product product, int quantity) {
        return new PlaceOrderRequest(memberId,
                List.of(new PlaceOrderRequest.Item(product.getId(), quantity)), usePoint, token);
    }

    protected long balance(Long memberId) {
        return accounts.findById(memberId).orElseThrow().getBalance();
    }

    protected int stock(Long productId) {
        return products.findById(productId).orElseThrow().getStock();
    }

    protected long countLedger(Long memberId, LedgerType type) {
        return ledgers.findByMemberIdOrderByIdAsc(memberId).stream().filter(l -> l.getType() == type).count();
    }

   
    protected long balanceFromLedger(Long memberId) {
        long sum = 0;
        for (PointLedger l : ledgers.findByMemberIdOrderByIdAsc(memberId)) {
            sum += (l.getType() == LedgerType.USE) ? -l.getAmount() : l.getAmount();
        }
        return sum;
    }

    
    protected String attempt(PlaceOrderRequest req, String key) {
        try {
            OrderResponse r = orderService.placeOrder(req, key);
            return r.status().name();
        } catch (MallException e) {
            return e.getCode();
        } catch (RuntimeException e) {
            return "ERROR:" + e.getClass().getSimpleName();
        }
    }

    protected static long count(List<String> results, String value) {
        return results.stream().filter(value::equals).count();
    }
}
