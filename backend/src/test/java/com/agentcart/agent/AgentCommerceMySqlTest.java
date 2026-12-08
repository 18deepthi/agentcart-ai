package com.agentcart.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.agentcart.agent.AgentProvider.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "AGENTCART_MYSQL_TESTS", matches = "true")
class AgentCommerceMySqlTest {
    private static final String CSRF = "X-CSRF-Token";
    private static final String HISTORY = "/api/agent/history";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager persistence;
    @MockitoBean AgentProvider provider;

    @BeforeEach
    void verifyDedicatedDatabase() {
        assertThat(db.queryForObject("select database()", String.class)).isEqualTo("agentcart_test");
    }

    @Test
    void agentCallsRealCommerceServicesButOnlyCheckoutEndpointApproves() throws Exception {
        Shopper shopper = shopper();
        Shopper outsider = shopper();
        int initialStock = stock(2);
        int initialOrders = orderCount();
        when(provider.source()).thenReturn("mock");
        when(provider.complete(anyList(), anyList(), anyBoolean(), anyBoolean())).thenReturn(new Reply(null, List.of(
                new Call("search", "searchProducts", "{\"q\":\"Ternline\"}"),
                new Call("add", "addToCart", "{\"productId\":2,\"quantity\":1}"),
                new Call("prepare", "prepareCheckout", "{}"),
                new Call("deny", "approveCheckout", "{}"))), new Reply("{}", List.of()));

        JsonNode result = body(send(shopper, """
                {"message":"Find Ternline and add one, then prepare for review.", "actions":[
                  {"tool":"addToCart","arguments":{"productId":2,"quantity":1}},
                  {"tool":"prepareCheckout","arguments":{}}
                ]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("mock"))
                .andExpect(jsonPath("$.products[0].sku").value("AUD-02"))
                .andExpect(jsonPath("$.cart.items[0].quantity").value(1))
                .andExpect(jsonPath("$.tools[3].code").value("UNKNOWN_TOOL"))
                .andExpect(jsonPath("$.checkoutProposal.status").value("PENDING")).andReturn());

        long id = result.at("/checkoutProposal/id").asLong();
        assertThat(result.at("/checkoutReviewPath").asText()).isEqualTo("/?proposal=" + id + "#checkout-review");
        assertThat(stock(2)).isEqualTo(initialStock);
        assertThat(orderCount()).isEqualTo(initialOrders);
        mvc.perform(get("/api/checkout/proposals/" + id).session(outsider.session())).andExpect(status().isNotFound());
        mvc.perform(get("/api/cart").session(outsider.session())).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/api/checkout/proposals/" + id + "/approve").session(shopper.session())
                        .header(CSRF, shopper.csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.simulated").value(true));
        persistence.flush();
        assertThat(stock(2)).isEqualTo(initialStock - 1);
        assertThat(orderCount()).isEqualTo(initialOrders + 1);
    }

    @Test
    void historyAndResetUseSessionBoundariesAndCsrf() throws Exception {
        Shopper a = shopper();
        Shopper b = shopper();
        mvc.perform(get(HISTORY)).andExpect(status().isNotFound());
        mvc.perform(post("/api/agent/messages").session(a.session()).header(CSRF, b.csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"write\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(provider);

        when(provider.source()).thenReturn("mock");
        when(provider.complete(anyList(), anyList(), anyBoolean(), anyBoolean()))
                .thenReturn(new Reply("{\"mode\":\"CLARIFY\",\"preference\":\"I prefer travel gear\"}", List.of()));
        send(a, "{\"message\":\"I prefer travel gear\"}").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(HISTORY).session(a.session())).andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.preferences[0]").value("I prefer travel gear"));
        mvc.perform(get(HISTORY).session(b.session())).andExpect(jsonPath("$.messages").isEmpty())
                .andExpect(jsonPath("$.preferences").isEmpty());
        mvc.perform(delete(HISTORY).session(a.session())).andExpect(status().isForbidden());
        mvc.perform(delete(HISTORY).session(a.session()).header(CSRF, a.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages").isEmpty());
        mvc.perform(get(HISTORY).session(a.session())).andExpect(jsonPath("$.preferences").isEmpty());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/agent/messages'].post.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/api/agent/messages'].post.responses['503']").exists())
                .andExpect(jsonPath("$.paths['/api/agent/messages'].post.parameters[0].name").value(CSRF));
    }

    private int stock(long id) {
        return db.queryForObject("select stock_quantity from products where id = ?", Integer.class, id);
    }

    private int orderCount() {
        return db.queryForObject("select count(*) from orders", Integer.class);
    }

    private ResultActions send(Shopper shopper, String message) throws Exception {
        return mvc.perform(post("/api/agent/messages").session(shopper.session())
                .header(CSRF, shopper.csrf()).contentType(MediaType.APPLICATION_JSON).content(message));
    }

    private Shopper shopper() throws Exception {
        MvcResult response = mvc.perform(get("/api/session")).andExpect(status().isOk()).andReturn();
        return new Shopper((MockHttpSession) response.getRequest().getSession(false), body(response).path("csrfToken").asText());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private record Shopper(MockHttpSession session, String csrf) {}
}
