package com.example.mall.service;

import org.springframework.http.HttpStatus;

/** 업무 예외. code 는 클라이언트/테스트가 분기하는 안정적인 식별자다. */
public class MallException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public MallException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public static MallException notFound(String code, String message) {
        return new MallException(HttpStatus.NOT_FOUND, code, message);
    }

    public static MallException badRequest(String code, String message) {
        return new MallException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static MallException outOfStock(Long productId) {
        return new MallException(HttpStatus.CONFLICT, "OUT_OF_STOCK", "재고가 부족합니다. productId=" + productId);
    }

    public static MallException insufficientPoint(Long memberId) {
        return new MallException(HttpStatus.CONFLICT, "INSUFFICIENT_POINT", "포인트가 부족합니다. memberId=" + memberId);
    }

    public static MallException idempotencyKeyReused() {
        return new MallException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED",
                "같은 Idempotency-Key 로 다른 내용의 요청이 들어왔습니다.");
    }
}
