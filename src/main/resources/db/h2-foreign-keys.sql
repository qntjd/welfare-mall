ALTER TABLE point_account ADD CONSTRAINT fk_account_member  FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE point_ledger  ADD CONSTRAINT fk_ledger_member   FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE point_ledger  ADD CONSTRAINT fk_ledger_order    FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;
ALTER TABLE orders        ADD CONSTRAINT fk_orders_member   FOREIGN KEY (member_id)  REFERENCES member (id)  ON DELETE RESTRICT;
ALTER TABLE order_item    ADD CONSTRAINT fk_item_order      FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;
ALTER TABLE order_item    ADD CONSTRAINT fk_item_product    FOREIGN KEY (product_id) REFERENCES product (id) ON DELETE RESTRICT;
ALTER TABLE payment       ADD CONSTRAINT fk_payment_order   FOREIGN KEY (order_id)   REFERENCES orders (id)  ON DELETE RESTRICT;