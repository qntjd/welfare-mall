CREATE TABLE member (
    id   BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(50) NOT NULL
) ENGINE = InnoDB;


CREATE TABLE point_account (
    member_id BIGINT PRIMARY KEY,
    balance   BIGINT NOT NULL,
    CONSTRAINT ck_point_balance CHECK (balance >= 0)
) ENGINE = InnoDB;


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
    unit_price BIGINT NOT NULL,                  
    KEY idx_order_item_order (order_id)
) ENGINE = InnoDB;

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

-- 물리 FK. ON DELETE RESTRICT : 자식 행이 있는 부모 행은 지울 수 없다.
ALTER TABLE point_account ADD CONSTRAINT fk_account_member  FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE point_ledger  ADD CONSTRAINT fk_ledger_member   FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE point_ledger  ADD CONSTRAINT fk_ledger_order    FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;
ALTER TABLE orders        ADD CONSTRAINT fk_orders_member   FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE order_item    ADD CONSTRAINT fk_item_order      FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;
ALTER TABLE order_item    ADD CONSTRAINT fk_item_product    FOREIGN KEY (product_id) REFERENCES product (id) ON DELETE RESTRICT;
ALTER TABLE payment       ADD CONSTRAINT fk_payment_order   FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;