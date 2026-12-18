package com.example.mall.web;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;

public record OrderResponse(
        String orderNo,
        OrderStatus status,
        long totalAmount,
        long pointAmount,
        long pgAmount,
        String failReason,
        boolean replayed) {

    public static OrderResponse of(Orders o, boolean replayed) {
        return new OrderResponse(o.getOrderNo(), o.getStatus(), o.getTotalAmount(),
                o.getPointAmount(), o.getPgAmount(), o.getFailReason(), replayed);
    }
}
