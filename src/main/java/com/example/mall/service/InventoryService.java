package com.example.mall.service;

import com.example.mall.config.ConcurrencyMode;
import com.example.mall.domain.Product;
import com.example.mall.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 재고 증감. 반드시 호출자의 트랜잭션 안에서만 실행된다(MANDATORY). */
@Service
public class InventoryService {

    private final ProductRepository products;
    private final ConcurrencyMode mode;
    private final long naiveDelayMs;

    public InventoryService(ProductRepository products,
                            @Value("${mall.concurrency-mode:SAFE}") ConcurrencyMode mode,
                            @Value("${mall.naive-delay-ms:0}") long naiveDelayMs) {
        this.products = products;
        this.mode = mode;
        this.naiveDelayMs = naiveDelayMs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void decrease(Long productId, int quantity) {
        if (mode == ConcurrencyMode.NAIVE) {
            decreaseNaively(productId, quantity);
            return;
        }
        // 검사와 차감을 한 문장으로: 동시 요청은 행 락에서 직렬화되고, 재고가 모자라면 영향 행이 0이다.
        if (products.decreaseStock(productId, quantity) == 0) {
            throw MallException.outOfStock(productId);
        }
    }

    /** 보상 트랜잭션에서 재고를 되돌린다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void increase(Long productId, int quantity) {
        products.increaseStock(productId, quantity);
    }

    /** 개선 전 상태 재현용: 읽고 → 검사하고 → 쓴다. 두 트랜잭션이 같은 값을 읽으면 갱신 손실이 난다. */
    private void decreaseNaively(Long productId, int quantity) {
        Product p = products.findById(productId)
                .orElseThrow(() -> MallException.notFound("PRODUCT_NOT_FOUND", "상품이 없습니다. productId=" + productId));
        if (p.getStock() < quantity) {
            throw MallException.outOfStock(productId);
        }
        sleepQuietly(naiveDelayMs);
        p.setStock(p.getStock() - quantity);   // 커밋 시점의 dirty checking 으로 UPDATE
    }

    static void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
