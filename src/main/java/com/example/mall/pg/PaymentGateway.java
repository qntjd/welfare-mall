package com.example.mall.pg;

/** PG 연동 경계. 실제 PG(토스페이먼츠 등)는 이 인터페이스의 구현체만 추가하면 된다. */
public interface PaymentGateway {

    /** 승인 요청. 거절이면 PgDeclinedException, 응답 불명이면 PgTimeoutException. */
    PgApproval approve(PgRequest request);

    /** 승인 취소(망취소). 승인되지 않은 건이면 아무 일도 하지 않는다. 여러 번 호출해도 안전해야 한다. */
    void cancel(String orderNo);

    /**
     * 이 주문번호의 승인 상태를 조회한다.
     * 응답 유실·프로세스 중단으로 결과를 모르는 주문을 PG 기록과 맞춰 보는 대사(reconciliation)용이다.
     */
    PgState inquire(String orderNo);
}
