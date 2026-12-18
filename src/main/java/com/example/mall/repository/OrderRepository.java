package com.example.mall.repository;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Orders, Long> {

    Optional<Orders> findByMemberIdAndIdempotencyKey(Long memberId, String idempotencyKey);

    Optional<Orders> findByOrderNo(String orderNo);

    long countByStatus(OrderStatus status);

    
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Orders o set o.status = :toStatus, o.failReason = :reason, o.updatedAt = :now "
            + "where o.id = :id and o.status = :fromStatus")
    int transition(@Param("id") Long id,
                   @Param("fromStatus") OrderStatus from,
                   @Param("toStatus") OrderStatus to,
                   @Param("reason") String reason,
                   @Param("now") Instant now);
}
