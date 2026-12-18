package com.example.mall.service;

import com.example.mall.config.ConcurrencyMode;
import com.example.mall.domain.LedgerType;
import com.example.mall.domain.PointAccount;
import com.example.mall.domain.PointLedger;
import com.example.mall.repository.PointAccountRepository;
import com.example.mall.repository.PointLedgerRepository;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 복지포인트 충전/사용/환불. 모든 변경은 원장(point_ledger)에 근거를 남긴다. */
@Service
public class PointService {

    private final PointAccountRepository accounts;
    private final PointLedgerRepository ledgers;
    private final ConcurrencyMode mode;
    private final long naiveDelayMs;

    public PointService(PointAccountRepository accounts,
                        PointLedgerRepository ledgers,
                        @Value("${mall.concurrency-mode:SAFE}") ConcurrencyMode mode,
                        @Value("${mall.naive-delay-ms:0}") long naiveDelayMs) {
        this.accounts = accounts;
        this.ledgers = ledgers;
        this.mode = mode;
        this.naiveDelayMs = naiveDelayMs;
    }

    /** 충전(데모/관리용). 주문과 무관하므로 order_id 는 null. */
    @Transactional
    public long charge(Long memberId, long amount) {
        if (amount <= 0) {
            throw MallException.badRequest("INVALID_AMOUNT", "충전 금액은 0보다 커야 합니다.");
        }
        if (accounts.existsById(memberId)) {
            accounts.increase(memberId, amount);
        } else {
            accounts.save(new PointAccount(memberId, amount));
        }
        long after = accounts.balanceOf(memberId);
        ledgers.save(new PointLedger(memberId, null, LedgerType.CHARGE, amount, after));
        return after;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void use(Long memberId, Long orderId, long amount) {
        if (mode == ConcurrencyMode.NAIVE) {
            useNaively(memberId, amount);
        } else if (accounts.decrease(memberId, amount) == 0) {
            throw MallException.insufficientPoint(memberId);
        }
        long after = accounts.balanceOf(memberId);
        ledgers.save(new PointLedger(memberId, orderId, LedgerType.USE, amount, after));
    }

    /** 보상 트랜잭션에서 사용 포인트를 돌려준다. (order_id, type) 유니크가 이중 환불을 막는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refund(Long memberId, Long orderId, long amount) {
        if (accounts.increase(memberId, amount) == 0) {
            throw new IllegalStateException("환불할 포인트 계정이 없습니다. memberId=" + memberId);
        }
        long after = accounts.balanceOf(memberId);
        ledgers.save(new PointLedger(memberId, orderId, LedgerType.REFUND, amount, after));
    }

    @Transactional(readOnly = true)
    public long balance(Long memberId) {
        Long balance = accounts.balanceOf(memberId);
        if (balance == null) {
            throw MallException.notFound("POINT_ACCOUNT_NOT_FOUND", "포인트 계정이 없습니다. memberId=" + memberId);
        }
        return balance;
    }

    @Transactional(readOnly = true)
    public List<PointLedger> ledger(Long memberId) {
        return ledgers.findByMemberIdOrderByIdAsc(memberId);
    }

    /** 개선 전 상태 재현용: 읽고 → 검사하고 → 쓴다. */
    private void useNaively(Long memberId, long amount) {
        PointAccount a = accounts.findById(memberId).orElseThrow(() -> MallException.insufficientPoint(memberId));
        if (a.getBalance() < amount) {
            throw MallException.insufficientPoint(memberId);
        }
        InventoryService.sleepQuietly(naiveDelayMs);
        a.setBalance(a.getBalance() - amount);
    }
}
