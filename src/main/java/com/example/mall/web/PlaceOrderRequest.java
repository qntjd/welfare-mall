package com.example.mall.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 주문 요청. usePoint 만큼은 복지포인트, 나머지는 PG(paymentToken)로 결제한다 (혼합결제).
 */
public record PlaceOrderRequest(
        @NotNull Long memberId,
        @NotEmpty List<@Valid Item> items,
        @PositiveOrZero long usePoint,
        String paymentToken) {

    public record Item(@NotNull Long productId, @Positive int quantity) {
    }

    /** 같은 Idempotency-Key 로 "다른 내용"이 오는 오용을 잡기 위한 요청 지문 */
    public String fingerprint() {
        String itemsPart = items.stream()
                .sorted(Comparator.comparing(Item::productId).thenComparing(Item::quantity))
                .map(i -> i.productId() + "x" + i.quantity())
                .collect(Collectors.joining(","));
        String raw = memberId + "|" + usePoint + "|" + (paymentToken == null ? "" : paymentToken) + "|" + itemsPart;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
