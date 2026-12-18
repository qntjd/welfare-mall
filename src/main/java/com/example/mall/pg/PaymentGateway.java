package com.example.mall.pg;


public interface PaymentGateway {

    /** 승인 요청. */
    PgApproval approve(PgRequest request);

    /** 승인 취소(망취소).  */
    void cancel(String orderNo);
}
