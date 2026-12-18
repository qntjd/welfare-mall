package com.example.mall.web;

import com.example.mall.domain.LedgerType;
import com.example.mall.service.PointService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/members/{memberId}/points")
public class PointController {

    private final PointService pointService;

    public PointController(PointService pointService) {
        this.pointService = pointService;
    }

    public record ChargeRequest(@Positive long amount) {
    }

    public record BalanceResponse(Long memberId, long balance) {
    }

    public record LedgerEntry(Long id, Long orderId, LedgerType type, long amount, long balanceAfter, Instant createdAt) {
    }

    @GetMapping
    public BalanceResponse balance(@PathVariable Long memberId) {
        return new BalanceResponse(memberId, pointService.balance(memberId));
    }

    @GetMapping("/ledger")
    public List<LedgerEntry> ledger(@PathVariable Long memberId) {
        return pointService.ledger(memberId).stream()
                .map(l -> new LedgerEntry(l.getId(), l.getOrderId(), l.getType(), l.getAmount(),
                        l.getBalanceAfter(), l.getCreatedAt()))
                .toList();
    }

    /** 데모용 충전 */
    @PostMapping("/charge")
    public BalanceResponse charge(@PathVariable Long memberId, @Valid @RequestBody ChargeRequest request) {
        return new BalanceResponse(memberId, pointService.charge(memberId, request.amount()));
    }
}
