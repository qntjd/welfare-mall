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

        
        OrderTxService.Reservation reservation;
        try {
            reservation = tx.reserve(req, idempotencyKey, hash);
        } catch (DataIntegrityViolationException e) {
            Orders existing = orders.findByMemberIdAndIdempotencyKey(req.memberId(), idempotencyKey)
                    .orElseThrow(() -> e);  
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

  
        if (reservation.pgAmount() > 0) {
            try {
                approval = gateway.approve(new PgRequest(order.getOrderNo(), reservation.pgAmount(), req.paymentToken()));
            } catch (PgDeclinedException e) {
                log.info("PG declined orderNo={} code={}", order.getOrderNo(), e.getCode());
                return fail(order, "PG_DECLINED:" + e.getCode(), PaymentStatus.DECLINED, null);
            } catch (PgTimeoutException e) {
              
                log.warn("PG timeout orderNo={}", order.getOrderNo());
                cancelQuietly(order.getOrderNo());
                return fail(order, "PG_TIMEOUT", PaymentStatus.CANCELED, null);
            } catch (RuntimeException e) {
                log.error("PG unexpected error orderNo={}", order.getOrderNo(), e);
                cancelQuietly(order.getOrderNo());
                return fail(order, "PG_ERROR", PaymentStatus.CANCELED, null);
            }
        }

        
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
            log.error("PG cancel failed orderNo={} — 수동/배치 대사 필요", orderNo, e);
        }
    }
}
