package com.example.mall;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.mall.domain.Product;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class ApiSmokeTest extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    private String body(Long memberId, Long productId, int qty, long usePoint, String token) {
        String tokenJson = token == null ? "null" : "\"" + token + "\"";
        return "{\"memberId\":" + memberId + ",\"items\":[{\"productId\":" + productId + ",\"quantity\":" + qty
                + "}],\"usePoint\":" + usePoint + ",\"paymentToken\":" + tokenJson + "}";
    }

    @Test
    @DisplayName("주문 201 → 같은 키 재요청 200(replayed) → 주문 조회 200")
    void createReplayAndGet() throws Exception {
        Product p = newProduct(1_000, 5);
        Long member = newMember(3_000);
        String json = body(member, p.getId(), 1, 1_000, null);

        String orderNo = com.jayway.jsonpath.JsonPath.read(
                mvc.perform(post("/api/orders").header("Idempotency-Key", "api-1")
                                .contentType(MediaType.APPLICATION_JSON).content(json))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("PAID"))
                        .andReturn().getResponse().getContentAsString(), "$.orderNo");

        mvc.perform(post("/api/orders").header("Idempotency-Key", "api-1")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayed").value(true));

        mvc.perform(get("/api/orders/" + orderNo)).andExpect(status().isOk());
        mvc.perform(get("/api/members/" + member + "/points")).andExpect(jsonPath("$.balance").value(2_000));
    }

    @Test
    @DisplayName("PG 거절은 402, 헤더 누락은 400, 재고 부족은 409")
    void errorStatuses() throws Exception {
        Product p = newProduct(1_000, 1);
        Long member = newMember(5_000);

        mvc.perform(post("/api/orders").header("Idempotency-Key", "api-2")
                        .contentType(MediaType.APPLICATION_JSON).content(body(member, p.getId(), 1, 0, "tok_decline")))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value("FAILED"));

        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON).content(body(member, p.getId(), 1, 1_000, null)))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/orders").header("Idempotency-Key", "api-3")
                        .contentType(MediaType.APPLICATION_JSON).content(body(member, p.getId(), 2, 2_000, null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
    }
}
