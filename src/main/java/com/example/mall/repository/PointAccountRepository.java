package com.example.mall.repository;

import com.example.mall.domain.PointAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PointAccountRepository extends JpaRepository<PointAccount, Long> {

   
    @Modifying(flushAutomatically = true)
    @Query("update PointAccount a set a.balance = a.balance - :amount where a.memberId = :memberId and a.balance >= :amount")
    int decrease(@Param("memberId") Long memberId, @Param("amount") long amount);

    @Modifying(flushAutomatically = true)
    @Query("update PointAccount a set a.balance = a.balance + :amount where a.memberId = :memberId")
    int increase(@Param("memberId") Long memberId, @Param("amount") long amount);

    
    @Query("select a.balance from PointAccount a where a.memberId = :memberId")
    Long balanceOf(@Param("memberId") Long memberId);
}
