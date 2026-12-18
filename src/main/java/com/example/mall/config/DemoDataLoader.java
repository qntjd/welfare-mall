package com.example.mall.config;

import com.example.mall.domain.Member;
import com.example.mall.domain.Product;
import com.example.mall.repository.MemberRepository;
import com.example.mall.repository.ProductRepository;
import com.example.mall.service.PointService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;


@Component
@Profile("demo")
public class DemoDataLoader implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataLoader.class);

    private final MemberRepository members;
    private final ProductRepository products;
    private final PointService points;

    public DemoDataLoader(MemberRepository members, ProductRepository products, PointService points) {
        this.members = members;
        this.products = products;
        this.points = points;
    }

    @Override
    public void run(String... args) {
        Member alice = members.save(new Member("alice"));
        Member bob = members.save(new Member("bob"));
        points.charge(alice.getId(), 50_000);
        points.charge(bob.getId(), 10_000);

        Product coffee = products.save(new Product("커피 기프티콘", 4_500, 100));
        Product chicken = products.save(new Product("치킨 상품권", 20_000, 10));
        Product ticket = products.save(new Product("영화 관람권", 12_000, 3));

        log.info("demo data: members={}, {} / products={}, {}, {}",
                alice.getId(), bob.getId(), coffee.getId(), chicken.getId(), ticket.getId());
    }
}
