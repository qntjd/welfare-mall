package com.example.mall.service;

import com.example.mall.domain.OrderItem;
import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;
import com.example.mall.domain.Payment;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.domain.Product;
import com.example.mall.pg.PgApproval;
import com.example.mall.repository.MemberRepository;
import com.example.mall.repository.OrderItemRepository;
import com.example.mall.repository.OrderRepository;
import com.example.mall.repository.PaymentRepository;
import com.example.mall.repository.ProductRepository;
import com.example.mall.web.PlaceOrderRequest;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문 처리의 "DB 트랜잭션 단위" 모음. PG 호출은 여기에 넣지 않는다(OrderService 가 트랜잭션 밖에서 호출).
 * <pre>
 *  Tx1 reserve     : 멱등 확인 → 주문(PENDING) 생성 → 재고 차감 → 포인트 차감   (커밋)
 *  (트랜잭션 밖)   : PG 승인 호출
 *  Tx2 confirmPaid : PENDING → PAID, 결제 기록                                  (성공 시)
 *  Tx2 compensate  : PENDING → FAILED, 재고 복구, 포인트 환불, 결제 기록          (실패 시)
 * </pre>
 * 락 순서는 항상 [주문 행 → 상품 행(id 오름차순) → 포인트 계정 행]으로 고정해 데드락을 피한다.
 */
@Service
public class OrderTxService {

    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final ProductRepository products;
    private final MemberRepository members;
    private final PaymentRepository payments;
    private final InventoryService inventory;
    private final PointService points;

    public OrderTxService(OrderRepository orders, OrderItemRepository orderItems, ProductRepository products,
                          MemberRepository members, PaymentRepository payments,
                          InventoryService inventory, PointService points) {
        this.orders = orders;
        this.orderItems = orderItems;
        this.products = products;
        this.members = members;
        this.payments = payments;
        this.inventory = inventory;
        this.points = points;
    }

    /** reserve 결과. replay=true 면 같은 멱등키로 이미 만들어진 주문을 돌려준 것이다. */
    public record Reservation(Orders order, long pgAmount, boolean replay) {
    }

    @Transactional
    public Reservation reserve(PlaceOrderRequest req, String idempotencyKey, String requestHash) {
        // 1) 멱등: 이미 같은 키의 주문이 있으면 새로 만들지 않고 그대로 돌려준다.
        Optional<Orders> existing = orders.findByMemberIdAndIdempotencyKey(req.memberId(), idempotencyKey);
        if (existing.isPresent()) {
            return replayOf(existing.get(), requestHash);
        }

        if (!members.existsById(req.memberId())) {
            throw MallException.notFound("MEMBER_NOT_FOUND", "회원이 없습니다. memberId=" + req.memberId());
        }

        // 2) 같은 상품이 여러 줄이면 합치고, id 오름차순으로 정렬(TreeMap) → 락 순서 고정
        Map<Long, Integer> merged = new TreeMap<>();
        for (PlaceOrderRequest.Item item : req.items()) {
            merged.merge(item.productId(), item.quantity(), Integer::sum);
        }

        long total = 0;
        Map<Long, Product> catalog = new TreeMap<>();
        for (Map.Entry<Long, Integer> e : merged.entrySet()) {
            Product p = products.findById(e.getKey())
                    .orElseThrow(() -> MallException.notFound("PRODUCT_NOT_FOUND", "상품이 없습니다. productId=" + e.getKey()));
            catalog.put(p.getId(), p);
            total = Math.addExact(total, Math.multiplyExact(p.getPrice(), (long) e.getValue()));
        }

        if (req.usePoint() > total) {
            throw MallException.badRequest("POINT_EXCEEDS_TOTAL", "사용 포인트가 주문 금액보다 큽니다.");
        }
        long pgAmount = total - req.usePoint();
        if (pgAmount > 0 && (req.paymentToken() == null || req.paymentToken().isBlank())) {
            throw MallException.badRequest("PAYMENT_TOKEN_REQUIRED", "포인트로 모자란 금액은 결제 수단이 필요합니다.");
        }

        // 3) 주문 INSERT 를 먼저 flush: 같은 키의 동시 요청은 여기서 유니크 위반으로 걸러진다.
        Orders order = orders.saveAndFlush(
                new Orders(req.memberId(), idempotencyKey, requestHash, total, req.usePoint(), pgAmount));

        // 4) 재고 차감(상품 id 오름차순) → 포인트 차감. 하나라도 실패하면 위 INSERT 까지 전부 롤백된다.
        for (Map.Entry<Long, Integer> e : merged.entrySet()) {
            inventory.decrease(e.getKey(), e.getValue());
            orderItems.save(new OrderItem(order.getId(), e.getKey(), e.getValue(), catalog.get(e.getKey()).getPrice()));
        }
        if (req.usePoint() > 0) {
            points.use(req.memberId(), order.getId(), req.usePoint());
        }
        return new Reservation(order, pgAmount, false);
    }

    /** PG 승인 후 주문 확정. approval 이 null 이면 포인트 전액 결제. */
    @Transactional
    public Orders confirmPaid(Long orderId, PgApproval approval) {
        Orders order = orders.findById(orderId)
                .orElseThrow(() -> MallException.notFound("ORDER_NOT_FOUND", "주문이 없습니다. id=" + orderId));
        String orderNo = order.getOrderNo();
        long pgAmount = order.getPgAmount();

        int changed = orders.transition(orderId, OrderStatus.PENDING, OrderStatus.PAID, null, Instant.now());
        if (changed == 0) {
            throw new IllegalStateException("PENDING 상태가 아닌 주문은 확정할 수 없습니다. orderNo=" + orderNo);
        }
        if (approval != null) {
            payments.save(new Payment(orderId, orderNo, approval.pgTxId(), PaymentStatus.APPROVED, pgAmount, null));
        }
        return orders.findById(orderId).orElseThrow();
    }

    /**
     * 보상: 재고 복구 + 포인트 환불 + 주문 FAILED.
     * 상태 전이(PENDING→FAILED)를 가장 먼저 시도해, 이미 끝난 주문이면 아무것도 하지 않는다 (재실행 안전).
     */
    @Transactional
    public Orders compensate(Long orderId, String reason, PaymentStatus pgStatus, String pgTxId) {
        Orders order = orders.findById(orderId)
                .orElseThrow(() -> MallException.notFound("ORDER_NOT_FOUND", "주문이 없습니다. id=" + orderId));
        Long memberId = order.getMemberId();
        String orderNo = order.getOrderNo();
        long pointAmount = order.getPointAmount();
        long pgAmount = order.getPgAmount();
        List<OrderItem> items = orderItems.findByOrderId(orderId).stream()
                .sorted(Comparator.comparing(OrderItem::getProductId))
                .toList();

        int changed = orders.transition(orderId, OrderStatus.PENDING, OrderStatus.FAILED, reason, Instant.now());
        if (changed == 0) {
            return orders.findById(orderId).orElseThrow();   // 이미 PAID/FAILED: 두 번 복구하지 않는다
        }

        for (OrderItem item : items) {
            inventory.increase(item.getProductId(), item.getQuantity());
        }
        if (pointAmount > 0) {
            points.refund(memberId, orderId, pointAmount);
        }
        if (pgStatus != null) {
            payments.save(new Payment(orderId, orderNo, pgTxId, pgStatus, pgAmount, reason));
        }
        return orders.findById(orderId).orElseThrow();
    }

    private Reservation replayOf(Orders existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw MallException.idempotencyKeyReused();
        }
        return new Reservation(existing, existing.getPgAmount(), true);
    }
}
