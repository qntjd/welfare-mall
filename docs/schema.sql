-- MySQL 8 기준 설계 DDL (docker-compose 로 컨테이너 초기화 시 자동 적용)
-- 물리 FK 는 두지 않는다: 정합성은 애플리케이션 트랜잭션 + 유니크/CHECK 제약으로 지키고,
-- 대용량 이관·배치 시 FK 로 인한 락/순서 제약을 피한다. (선택 이유는 docs/design.md)

CREATE TABLE member (
    id   BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(50) NOT NULL
) ENGINE = InnoDB;

-- 복지포인트 잔액 (결과값). 근거는 point_ledger.
CREATE TABLE point_account (
    member_id BIGINT PRIMARY KEY,
    balance   BIGINT NOT NULL,
    CONSTRAINT ck_point_balance CHECK (balance >= 0)
) ENGINE = InnoDB;

-- 포인트 원장. (order_id, type) 유니크 → 한 주문에 USE 1회, REFUND 1회만 가능.
-- CHARGE 는 order_id 가 NULL 이고, MySQL 유니크 인덱스는 NULL 중복을 허용한다.
CREATE TABLE point_ledger (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id     BIGINT      NOT NULL,
    order_id      BIGINT      NULL,
    type          VARCHAR(10) NOT NULL,          -- CHARGE | USE | REFUND
    amount        BIGINT      NOT NULL,          -- 항상 양수, 방향은 type 이 결정
    balance_after BIGINT      NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    UNIQUE KEY uk_ledger_order_type (order_id, type),
    KEY idx_ledger_member (member_id, id)
) ENGINE = InnoDB;

CREATE TABLE product (
    id    BIGINT AUTO_INCREMENT PRIMARY KEY,
    name  VARCHAR(100) NOT NULL,
    price BIGINT       NOT NULL,
    stock INT          NOT NULL,
    CONSTRAINT ck_product_stock CHECK (stock >= 0)
) ENGINE = InnoDB;

-- 주문. (member_id, idempotency_key) 유니크가 중복 주문의 최종 방어선.
CREATE TABLE orders (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no        VARCHAR(40)  NOT NULL,
    member_id       BIGINT       NOT NULL,
    idempotency_key VARCHAR(64)  NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,      -- 같은 키로 다른 요청이 오는 오용 감지
    status          VARCHAR(10)  NOT NULL,      -- PENDING | PAID | FAILED
    total_amount    BIGINT       NOT NULL,
    point_amount    BIGINT       NOT NULL,
    pg_amount       BIGINT       NOT NULL,
    fail_reason     VARCHAR(100) NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    UNIQUE KEY uk_orders_order_no (order_no),
    UNIQUE KEY uk_orders_member_idem (member_id, idempotency_key),
    KEY idx_orders_status_created (status, created_at)   -- PENDING 장기 체류 건 대사용
) ENGINE = InnoDB;

CREATE TABLE order_item (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id   BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    quantity   INT    NOT NULL,
    unit_price BIGINT NOT NULL,                  -- 주문 시점 단가 스냅샷
    KEY idx_order_item_order (order_id)
) ENGINE = InnoDB;

-- PG 결제 시도 기록 (주문당 1건). 포인트 전액 결제 주문은 행이 없다.
CREATE TABLE payment (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id    BIGINT       NOT NULL,
    order_no    VARCHAR(40)  NOT NULL,
    pg_tx_id    VARCHAR(60)  NULL,
    status      VARCHAR(10)  NOT NULL,           -- APPROVED | DECLINED | CANCELED
    amount      BIGINT       NOT NULL,
    fail_reason VARCHAR(100) NULL,
    created_at  DATETIME(6)  NOT NULL,
    UNIQUE KEY uk_payment_order (order_id)
) ENGINE = InnoDB;
