package com.example.mall.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;


@Entity
@Table(name = "orders",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_orders_order_no", columnNames = "order_no"),
                @UniqueConstraint(name = "uk_orders_member_idem", columnNames = {"member_id", "idempotency_key"})
        },
        indexes = @Index(name = "idx_orders_status_created", columnList = "status, created_at"))
public class Orders {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_no", nullable = false, length = 40)
    private String orderNo;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "idempotency_key", nullable = false, length = 64)
    private String idempotencyKey;

    
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private OrderStatus status;

    @Column(name = "total_amount", nullable = false)
    private long totalAmount;

    @Column(name = "point_amount", nullable = false)
    private long pointAmount;

    @Column(name = "pg_amount", nullable = false)
    private long pgAmount;

    @Column(name = "fail_reason", length = 100)
    private String failReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Orders() {
    }

    public Orders(Long memberId, String idempotencyKey, String requestHash,
                  long totalAmount, long pointAmount, long pgAmount) {
        this.orderNo = "ORD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        this.memberId = memberId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.status = OrderStatus.PENDING;
        this.totalAmount = totalAmount;
        this.pointAmount = pointAmount;
        this.pgAmount = pgAmount;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public long getTotalAmount() {
        return totalAmount;
    }

    public long getPointAmount() {
        return pointAmount;
    }

    public long getPgAmount() {
        return pgAmount;
    }

    public String getFailReason() {
        return failReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
