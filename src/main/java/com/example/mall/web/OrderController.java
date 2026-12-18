package com.example.mall.web;

import com.example.mall.repository.OrderRepository;
import com.example.mall.service.MallException;
import com.example.mall.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final int MAX_KEY_LENGTH = 64;

    private final OrderService orderService;
    private final OrderRepository orders;

    public OrderController(OrderService orderService, OrderRepository orders) {
        this.orderService = orderService;
        this.orders = orders;
    }

    /**
     * 주문 생성. Idempotency-Key 헤더 필수 (클라이언트가 주문 시도마다 UUID 를 하나 만들어 재시도 시 재사용).
     * 201 결제 완료 / 200 같은 키의 기존 결과 재반환 / 202 처리 중 / 402 결제 실패(재고·포인트는 이미 복구됨)
     */
    @PostMapping
    public ResponseEntity<OrderResponse> place(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw MallException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key 는 1~" + MAX_KEY_LENGTH + "자여야 합니다.");
        }
        OrderResponse response = orderService.placeOrder(request, idempotencyKey);
        HttpStatus status = switch (response.status()) {
            case PAID -> response.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
            case FAILED -> HttpStatus.PAYMENT_REQUIRED;
            case PENDING -> HttpStatus.ACCEPTED;
        };
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping("/{orderNo}")
    public OrderResponse get(@PathVariable String orderNo) {
        return orders.findByOrderNo(orderNo)
                .map(o -> OrderResponse.of(o, false))
                .orElseThrow(() -> MallException.notFound("ORDER_NOT_FOUND", "주문이 없습니다. orderNo=" + orderNo));
    }
}
