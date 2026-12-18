package com.example.mall.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Check;

/** 회원 1명당 복지포인트 계정 1개. */
@Entity
@Table(name = "point_account")
@Check(constraints = "balance >= 0")
public class PointAccount {

    @Id
    @Column(name = "member_id")
    private Long memberId;

    @Column(nullable = false)
    private long balance;

    protected PointAccount() {
    }

    public PointAccount(Long memberId, long balance) {
        this.memberId = memberId;
        this.balance = balance;
    }

    public Long getMemberId() {
        return memberId;
    }

    public long getBalance() {
        return balance;
    }

    /** NAIVE 모드(개선 전 재현)에서만 사용한다. */
    public void setBalance(long balance) {
        this.balance = balance;
    }
}
