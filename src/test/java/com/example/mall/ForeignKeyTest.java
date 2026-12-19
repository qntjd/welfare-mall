package com.example.mall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.example.mall.domain.Product;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class ForeignKeyTest extends IntegrationTestBase {

    @Test
    @DisplayName("없는 주문을 가리키는 order_item 은 넣을 수 없다")
    void orphanOrderItemIsRejected() {
        Product p = newProduct(1_000, 5);

        Throwable t = catchThrowable(() -> jdbc.update(
                "insert into order_item (order_id, product_id, quantity, unit_price) values (?, ?, ?, ?)",
                999_999L, p.getId(), 1, 1_000L));

        assertThat(t).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orderItems.count()).isZero();
        Evidence.write("fk-orphan-order-item", List.of(
                "insert order_item(order_id=999999) -> rejected",
                "cause=" + shortCause(t)));
    }

    @Test
    @DisplayName("자식(order_item, 원장)이 있는 주문은 삭제할 수 없다")
    void parentWithChildrenCannotBeDeleted() {
        Product p = newProduct(1_000, 5);
        Long member = newMember(5_000);
        orderService.placeOrder(request(member, 1_000, null, p, 1), "fk-key");
        Long orderId = orders.findAll().get(0).getId();

        Throwable t = catchThrowable(() -> jdbc.update("delete from orders where id = ?", orderId));

        assertThat(t).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orders.count()).isEqualTo(1);
        Evidence.write("fk-delete-parent-with-child", List.of(
                "delete orders(id=" + orderId + ") -> rejected",
                "cause=" + shortCause(t)));
    }

    private static String shortCause(Throwable t) {
        String msg = ((DataIntegrityViolationException) t).getMostSpecificCause().getMessage();
        String first = msg.lines().findFirst().orElse("");
        return first.length() > 200 ? first.substring(0, 200) : first;
    }
}