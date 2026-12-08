package com.agentcart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "AGENTCART_MYSQL_TESTS", matches = "true")
class CommerceMySqlTest {
    private static final String HEADER = "X-CSRF-Token";
    private static final String CART = "/api/cart";
    private static final String PROPOSALS = "/api/checkout/proposals";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate database;
    @Autowired ObjectMapper json;

    @BeforeEach
    void resetFixture() {
        assertThat(database.queryForObject("select database()", String.class))
                .as("integration tests require a dedicated test database")
                .isEqualTo("agentcart_test");
        database.update("delete from order_items");
        database.update("delete from orders");
        database.update("delete from checkout_proposals");
        database.update("delete from cart_items");
        database.update("delete from carts");
        database.update("update products set stock_quantity = 12, unit_price = 69.00 where id = 1");
    }

    @Test
    void verifiesMigrationsAndCatalogDiscovery() throws Exception {
        assertThat(count("select count(*) from flyway_schema_history where success = true")).isEqualTo(2);
        assertThat(count("select count(*) from products")).isEqualTo(30);
        assertThat(count("select count(distinct category) from products")).isEqualTo(5);
        mvc.perform(get("/api/products").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(30))
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get("/api/products").param("q", "speaker").param("category", "audio")
                        .param("maxPrice", "50").param("inStock", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].sku").value("AUD-03"));
        mvc.perform(get("/api/products/recommendations").param("category", "Audio").param("limit", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].sku").value("AUD-05"))
                .andExpect(jsonPath("$[1].sku").value("AUD-02"));
        mvc.perform(get("/api/products/compare").param("ids", "1,2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.products", hasSize(2)))
                .andExpect(jsonPath("$.specKeys[0]").value("Connection"));
        mvc.perform(get("/api/products/6/inventory")).andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
        mvc.perform(get("/api/products/9999")).andExpect(status().isNotFound());
        mvc.perform(get("/api/products").param("size", "0"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/api/products").param("q", "%"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/checkout/proposals/{id}/approve'].post.parameters[1].name")
                        .value(HEADER))
                .andExpect(jsonPath("$.paths['/api/checkout/proposals'].post.responses['201']").exists());
    }

    @Test
    void enforcesBudgetStockValidationAndCsrf() throws Exception {
        Shopper shopper = shopper();
        mvc.perform(put(CART + "/items/1").session(shopper.session()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":1}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_REQUIRED"));
        write(shopper, CART + "/items/1", "{\"quantity\":1.5}").andExpect(status().isBadRequest());
        write(shopper, CART + "/items/1", "{\"quantity\":0}").andExpect(status().isBadRequest());
        write(shopper, CART + "/budget", "{}").andExpect(status().isBadRequest());
        write(shopper, CART + "/budget", "{\"amount\":\"69.00\"}").andExpect(status().isOk());
        quantity(shopper, 2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BUDGET_EXCEEDED"));
        quantity(shopper, 13).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));
        quantity(shopper, 1).andExpect(status().isOk()).andExpect(jsonPath("$.total").value("69.00"));
        mvc.perform(get(CART + "/validation").session(shopper.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true));
        database.update("update products set unit_price = 70 where id = 1");
        mvc.perform(get(CART + "/validation").session(shopper.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.issues[0].code").value("BUDGET_EXCEEDED"));
        mvc.perform(delete(CART + "/items/1").session(shopper.session()).header(HEADER, shopper.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
        write(shopper, CART + "/budget", "{\"amount\":null}").andExpect(status().isOk())
                .andExpect(jsonPath("$.budget").isEmpty());
    }

    @Test
    void approvalCreatesOneOrderAndReceiptAndDecrementsStock() throws Exception {
        Shopper shopper = shopper();
        quantity(shopper, 2).andExpect(status().isOk());
        long proposal = prepare(shopper);
        assertThat(stock()).isEqualTo(12);
        assertThat(count("select count(*) from orders")).isZero();
        mvc.perform(get(PROPOSALS + "/" + proposal).session(shopper.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value("138.00"));
        approval(shopper, proposal, false).andExpect(status().isBadRequest());
        long receipt = body(approval(shopper, proposal, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.simulated").value(true)).andReturn()).get("id").asLong();
        approval(shopper, proposal, true).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(receipt));
        mvc.perform(get("/api/orders/" + receipt).session(shopper.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(2));
        mvc.perform(get(CART).session(shopper.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        assertThat(stock()).isEqualTo(10);
        assertThat(count("select count(*) from orders")).isEqualTo(1);
        assertThat(count("select count(*) from order_items")).isEqualTo(1);
    }

    @Test
    void rejectsForeignRejectedExpiredAndStaleProposals() throws Exception {
        Shopper shopper = shopper();
        Shopper outsider = shopper();
        quantity(shopper, 1).andExpect(status().isOk());
        long proposal = prepare(shopper);
        approval(outsider, proposal, true).andExpect(status().isNotFound());
        mvc.perform(get(CART).session(outsider.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(post(PROPOSALS + "/" + proposal + "/reject").session(shopper.session())
                        .header(HEADER, shopper.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        approval(shopper, proposal, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_NOT_PENDING"));

        long expired = prepare(shopper);
        database.update("update checkout_proposals set expires_at = UTC_TIMESTAMP(6) - interval 1 minute where id = ?", expired);
        approval(shopper, expired, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_EXPIRED"));

        long stale = prepare(shopper);
        quantity(shopper, 2).andExpect(status().isOk());
        approval(shopper, stale, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PROPOSAL"));
        assertThat(stock()).isEqualTo(12);
        assertThat(count("select count(*) from orders")).isZero();
    }

    @Test
    void priceChangePreventsAnyOrderOrInventoryWrite() throws Exception {
        Shopper shopper = shopper();
        quantity(shopper, 1).andExpect(status().isOk());
        long proposal = prepare(shopper);
        database.update("update products set unit_price = 70 where id = 1");
        approval(shopper, proposal, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"));
        assertThat(stock()).isEqualTo(12);
        assertThat(count("select count(*) from orders")).isZero();
    }

    @Test
    void concurrentCartsCannotOversellAndOtherSessionsCannotReadReceipt() throws Exception {
        database.update("update products set stock_quantity = 1 where id = 1");
        Shopper first = shopper();
        Shopper second = shopper();
        quantity(first, 1).andExpect(status().isOk());
        quantity(second, 1).andExpect(status().isOk());
        long firstProposal = prepare(first);
        long secondProposal = prepare(second);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        MvcResult firstResult;
        MvcResult secondResult;
        try {
            var firstApproval = pool.submit(() -> { start.await(); return approval(first, firstProposal, true).andReturn(); });
            var secondApproval = pool.submit(() -> { start.await(); return approval(second, secondProposal, true).andReturn(); });
            start.countDown();
            firstResult = firstApproval.get(10, TimeUnit.SECONDS);
            secondResult = secondApproval.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(List.of(firstResult.getResponse().getStatus(), secondResult.getResponse().getStatus()))
                .containsExactlyInAnyOrder(200, 409);
        boolean firstWon = firstResult.getResponse().getStatus() == 200;
        long receipt = body(firstWon ? firstResult : secondResult).get("id").asLong();
        assertThat(body(firstWon ? secondResult : firstResult).get("code").asText()).isEqualTo("INSUFFICIENT_STOCK");
        mvc.perform(get("/api/orders/" + receipt).session(firstWon ? second.session() : first.session()))
                .andExpect(status().isNotFound());
        assertThat(stock()).isZero();
        assertThat(count("select count(*) from orders")).isEqualTo(1);
    }

    private Shopper shopper() throws Exception {
        MvcResult result = mvc.perform(get("/api/session")).andExpect(status().isOk()).andReturn();
        return new Shopper((MockHttpSession) result.getRequest().getSession(false), body(result).get("csrfToken").asText());
    }

    private ResultActions quantity(Shopper shopper, int quantity) throws Exception {
        return write(shopper, CART + "/items/1", "{\"quantity\":" + quantity + "}");
    }

    private ResultActions write(Shopper shopper, String path, String content) throws Exception {
        return mvc.perform(put(path)
                .session(shopper.session()).header(HEADER, shopper.csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private long prepare(Shopper shopper) throws Exception {
        return body(mvc.perform(post(PROPOSALS).session(shopper.session()).header(HEADER, shopper.csrf()))
                .andExpect(status().isCreated()).andReturn()).get("id").asLong();
    }

    private ResultActions approval(Shopper shopper, long proposal, boolean approved) throws Exception {
        return mvc.perform(post(PROPOSALS + "/" + proposal + "/approve").session(shopper.session())
                .header(HEADER, shopper.csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"approved\":" + approved + "}"));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private int stock() {
        return count("select stock_quantity from products where id = 1");
    }

    private int count(String sql) {
        return database.queryForObject(sql, Integer.class);
    }

    private record Shopper(MockHttpSession session, String csrf) {}
}
