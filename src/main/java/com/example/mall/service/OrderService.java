package com.example.mall.service;

import com.example.mall.domain.Orders;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.pg.PaymentGateway;
import com.example.mall.pg.PgApproval;
import com.example.mall.pg.PgDeclinedException;
import com.example.mall.pg.PgRequest;
import com.example.mall.pg.PgTimeoutException;
import com.example.mall.repository.OrderRepository;
import com.example.mall.web.OrderResponse;
import com.example.mall.web.PlaceOrderRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 주문 오케스트레이션. 이 클래스에는 @Transactional 을 붙이지 않는다.
 * PG 호출(느린 네트워크 I/O) 동안 DB 락과 커넥션을 붙잡지 않기 위해서다.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderTxService tx;
    private final OrderRepository orders;
    private final PaymentGateway gateway;

    public OrderService(OrderTxService tx, OrderRepository orders, PaymentGateway gateway) {
        this.tx = tx;
        this.orders = orders;
        this.gateway = gateway;
    }

    public OrderResponse placeOrder(PlaceOrderRequest req, String idempotencyKey) {
        String hash = req.fingerprint();

        // Tx1: 재고·포인트 확보 + 주문(PENDING). 동시에 같은 키가 오면 유니크 제약이 한 건만 통과시킨다.
        OrderTxService.Reservation reservation;
        try {
            reservation = tx.reserve(req, idempotencyKey, hash);
        } catch (DataIntegrityViolationException e) {
            Orders existing = orders.findByMemberIdAndIdempotencyKey(req.memberId(), idempotencyKey)
                    .orElseThrow(() -> e);   // 멱등키 충돌이 아닌 다른 무결성 위반이면 그대로 던진다
            if (!existing.getRequestHash().equals(hash)) {
                throw MallException.idempotencyKeyReused();
            }
            return OrderResponse.of(existing, true);
        }
        if (reservation.replay()) {
            return OrderResponse.of(reservation.order(), true);
        }

        Orders order = reservation.order();
        PgApproval approval = null;

        // PG 승인: 트랜잭션 밖
        if (reservation.pgAmount() > 0) {
            try {
                approval = gateway.approve(new PgRequest(order.getOrderNo(), reservation.pgAmount(), req.paymentToken()));
            } catch (PgDeclinedException e) {
                log.info("PG declined orderNo={} code={}", order.getOrderNo(), e.getCode());
                return fail(order, "PG_DECLINED:" + e.getCode(), PaymentStatus.DECLINED, null);
            } catch (PgTimeoutException e) {
                // 응답 불명: PG 에는 승인이 남았을 수 있다 → 먼저 취소(망취소), 그 다음 보상
                log.warn("PG timeout orderNo={}", order.getOrderNo());
                cancelQuietly(order.getOrderNo());
                return fail(order, "PG_TIMEOUT", PaymentStatus.CANCELED, null);
            } catch (RuntimeException e) {
                log.error("PG unexpected error orderNo={}", order.getOrderNo(), e);
                cancelQuietly(order.getOrderNo());
                return fail(order, "PG_ERROR", PaymentStatus.CANCELED, null);
            }
        }

        // Tx2: 확정. 여기서 실패하면 PG 에는 승인이 있고 우리 DB 에는 없는 상태이므로 취소 + 보상.
        try {
            return OrderResponse.of(tx.confirmPaid(order.getId(), approval), false);
        } catch (RuntimeException e) {
            log.error("confirm failed orderNo={}", order.getOrderNo(), e);
            if (approval != null) {
                cancelQuietly(order.getOrderNo());
            }
            return fail(order, "CONFIRM_FAILED", approval != null ? PaymentStatus.CANCELED : null,
                    approval != null ? approval.pgTxId() : null);
        }
    }

    private OrderResponse fail(Orders order, String reason, PaymentStatus pgStatus, String pgTxId) {
        return OrderResponse.of(tx.compensate(order.getId(), reason, pgStatus, pgTxId), false);
    }

    private void cancelQuietly(String orderNo) {
        try {
            gateway.cancel(orderNo);
        } catch (RuntimeException e) {
            // 취소 실패는 대사(reconciliation) 대상이다. README 의 한계 항목 참고.
            log.error("PG cancel failed orderNo={} — 수동/배치 대사 필요", orderNo, e);
        }
    }
}
