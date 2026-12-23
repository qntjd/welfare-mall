package com.example.mall.pg;

/** PG 에 조회한 거래의 현재 상태. */
public enum PgState {
    /** PG 에 이 주문번호의 승인 기록이 없다 (거절됐거나 요청이 PG 에 닿지 않았다). */
    NOT_FOUND,
    /** 승인이 살아 있다 (고객에게 청구된 상태). */
    APPROVED,
    /** 승인이 취소됐다. */
    CANCELED
}
