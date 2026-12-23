package com.example.mall.service;

import com.example.mall.domain.OrderStatus;
import com.example.mall.domain.Orders;
import com.example.mall.domain.PaymentStatus;
import com.example.mall.pg.PaymentGateway;
import com.example.mall.pg.PgState;
import com.example.mall.repository.OrderRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 오래 PENDING 으로 남은 주문을 PG 기록과 맞춰 보고 정리하는 복구(대사) 배치의 본체.
 * 이 클래스에는 @Transactional 을 붙이지 않는다. PG 호출 동안 DB 트랜잭션을 쥐지 않기 위해서다.
 *
 * <h3>PENDING 이 남는 경우</h3>
 * Tx1(재고·포인트 확보) 커밋 뒤에 프로세스가 죽었거나, PG 승인 뒤 확정(Tx2)과 보상이 모두 실패한 경우.
 *
 * <h3>정책</h3>
 * 요청 당시의 맥락을 잃은 주문이므로 기존 실패 처리와 같은 방향(취소 + 보상)으로 정리한다.
 * "승인이 살아 있으면 주문을 확정한다"는 정책도 가능하지만 이는 비즈니스 결정이라 택하지 않았다.
 * <ol>
 *   <li>PG 결제 금액이 있으면 PG 에 승인 상태를 조회한다.</li>
 *   <li>승인이 살아 있으면 PG 취소를 <b>먼저</b> 호출한다. 취소가 실패하면 주문을 PENDING 으로 그대로 두어
 *       다음 실행에서 다시 시도한다 (취소는 여러 번 호출해도 안전해야 한다). 보상을 먼저 하면 실패한 취소를
 *       다시 찾을 방법이 없어진다.</li>
 *   <li>보상({@link OrderTxService#compensate})은 PENDING→FAILED 조건부 전이를 맨 앞에서 하므로
 *       여러 번, 여러 인스턴스에서 동시에 실행해도 한 번만 반영된다.</li>
 * </ol>
 *
 * <h3>전제와 한계</h3>
 * <ul>
 *   <li>stale-after 는 가장 느린 정상 요청(PG 타임아웃 + 트랜잭션)보다 충분히 길어야 한다. 아직 처리 중인 요청을
 *       잘못 건드리지 않기 위해서다. 기본 10분.</li>
 *   <li>결과 집계(recovered)는 참고용이다. 여러 인스턴스가 같은 주문을 동시에 정리하면 중복 집계될 수 있으나
 *       DB 상태(재고·포인트·원장)는 한 번만 반영된다.</li>
 *   <li>PG 가 모의 구현이라 조회 API 의 실제 응답 형식·지연은 검증하지 못했다.</li>
 * </ul>
 */
@Service
public class PendingOrderRecoveryService {

    public static final String REASON = "STALE_PENDING";

    private static final Logger log = LoggerFactory.getLogger(PendingOrderRecoveryService.class);

    private final OrderRepository orders;
    private final OrderTxService tx;
    private final PaymentGateway gateway;
    private final long staleAfterSeconds;
    private final int batchSize;

    public PendingOrderRecoveryService(OrderRepository orders, OrderTxService tx, PaymentGateway gateway,
                                       @Value("${mall.recovery.stale-after-seconds:600}") long staleAfterSeconds,
                                       @Value("${mall.recovery.batch-size:100}") int batchSize) {
        this.orders = orders;
        this.tx = tx;
        this.gateway = gateway;
        this.staleAfterSeconds = staleAfterSeconds;
        this.batchSize = batchSize;
    }

    /**
     * @param scanned    조회된 오래된 PENDING 주문 수
     * @param recovered  FAILED 로 정리된 주문 수 (참고용 집계)
     * @param pgCanceled 그중 이번에 PG 승인을 취소한 주문 수
     * @param failed     PG 조회·취소 또는 보상이 예외로 실패해 PENDING 으로 남긴 주문 수 (다음 실행에서 재시도)
     * @param skipped    처리 직전에 다른 흐름이 먼저 끝낸 주문 수
     */
    public record Result(int scanned, int recovered, int pgCanceled, int failed, int skipped) {
    }

    /** 설정된 기준(기본 10분)보다 오래된 PENDING 주문을 정리한다. */
    public Result recoverStale() {
        return recoverStale(Instant.now().minusSeconds(staleAfterSeconds));
    }

    /** createdBefore 이전에 생성된 PENDING 주문을 한 번에 최대 batch-size 건 정리한다. */
    public Result recoverStale(Instant createdBefore) {
        List<Orders> stale = orders.findByStatusAndCreatedAtBeforeOrderByIdAsc(
                OrderStatus.PENDING, createdBefore, PageRequest.of(0, batchSize));

        int recovered = 0;
        int pgCanceled = 0;
        int failed = 0;
        int skipped = 0;
        for (Orders order : stale) {
            try {
                boolean canceledNow = false;
                PaymentStatus pgStatus = null;
                if (order.getPgAmount() > 0) {
                    PgState pg = gateway.inquire(order.getOrderNo());
                    if (pg == PgState.APPROVED) {
                        gateway.cancel(order.getOrderNo());   // 실패하면 예외 → PENDING 유지, 다음 실행에서 재시도
                        canceledNow = true;
                        pgStatus = PaymentStatus.CANCELED;
                    } else if (pg == PgState.CANCELED) {
                        pgStatus = PaymentStatus.CANCELED;
                    }
                }
                Orders after = tx.compensate(order.getId(), REASON, pgStatus, null);
                if (after.getStatus() == OrderStatus.FAILED && REASON.equals(after.getFailReason())) {
                    recovered++;
                    if (canceledNow) {
                        pgCanceled++;
                    }
                } else {
                    skipped++;   // 그 사이 정상 흐름이 PAID/FAILED 로 끝냈다
                }
            } catch (RuntimeException e) {
                failed++;
                log.error("PENDING 복구 실패 orderNo={} — 주문은 PENDING 으로 남고 다음 실행에서 재시도", order.getOrderNo(), e);
            }
        }
        if (!stale.isEmpty()) {
            log.info("PENDING 복구 scanned={} recovered={} pgCanceled={} failed={} skipped={}",
                    stale.size(), recovered, pgCanceled, failed, skipped);
        }
        return new Result(stale.size(), recovered, pgCanceled, failed, skipped);
    }
}
