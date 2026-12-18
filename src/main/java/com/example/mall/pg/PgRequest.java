package com.example.mall.pg;

public record PgRequest(String orderNo, long amount, String paymentToken) {
}
