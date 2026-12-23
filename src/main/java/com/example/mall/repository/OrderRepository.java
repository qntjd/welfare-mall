package com.example.mall.repository;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Orders, Long> {

    Optional<Orders> findByMemberIdAndIdempotencyKey(Long memberId, String idempotencyKey);

    Optional<Orders> findByOrderNo(String orderNo);

    long countByStatus(OrderStatus status);

    /**
     * 오래된 PENDING 주문을 id 순으로 한 번에 최대 pageable 크기만큼 조회한다 (복구 배치용).
     * (status, created_at) 인덱스를 탄다.
     */
    List<Orders> findByStatusAndCreatedAtBeforeOrderByIdAsc(OrderStatus status, Instant createdBefore, Pageable pageable);

    /**
     * 상태 전이를 조건부 UPDATE 로 수행한다 (PENDING → PAID/FAILED).
     * 영향 행이 1이면 "내가 전이시켰다", 0이면 "이미 다른 흐름이 끝냈다" → 보상/확정이 두 번 실행되지 않는다.
     * clearAutomatically: 벌크 UPDATE 후 오래된 엔티티가 캐시에 남지 않도록 비운다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Orders o set o.status = :toStatus, o.failReason = :reason, o.updatedAt = :now "
            + "where o.id = :id and o.status = :fromStatus")
    int transition(@Param("id") Long id,
                   @Param("fromStatus") OrderStatus from,
                   @Param("toStatus") OrderStatus to,
                   @Param("reason") String reason,
                   @Param("now") Instant now);
}
