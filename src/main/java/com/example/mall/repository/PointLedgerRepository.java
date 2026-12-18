package com.example.mall.repository;

import com.example.mall.domain.PointLedger;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PointLedgerRepository extends JpaRepository<PointLedger, Long> {

    List<PointLedger> findByMemberIdOrderByIdAsc(Long memberId);
}
