package com.agentcart.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "GROQ_API_KEY", matches = "\\S+")
class GroqLiveIT {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void groqNativeCallsRetrieveARealCatalogProduct() throws Exception {
        var start = mvc.perform(get("/api/session")).andExpect(status().isOk()).andReturn();
        String csrf = json.readTree(start.getResponse().getContentAsByteArray()).path("csrfToken").asText();
        mvc.perform(post("/api/agent/messages")
                        .session((MockHttpSession) start.getRequest().getSession(false))
                        .header("X-CSRF-Token", csrf).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Look up Ternline Earbuds by searching for the exact query Ternline.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("groq"))
                .andExpect(jsonPath("$.state").value("COMPLETE"))
                .andExpect(jsonPath("$.tools[?(@.status == 'SUCCEEDED')].tool", hasItem("searchProducts")))
                .andExpect(jsonPath("$.products[*].sku", hasItem("AUD-02")));
    }
}
