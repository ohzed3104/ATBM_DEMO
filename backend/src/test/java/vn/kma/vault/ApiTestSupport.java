package vn.kma.vault;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class ApiTestSupport {
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    String email() { return UUID.randomUUID() + "@example.test"; }

    JsonNode account(String email) throws Exception {
        var credentials = Map.of("email", email, "password", "Demo-test-password");
        api.perform(body(post("/api/auth/register"), credentials)).andExpect(status().isAccepted());
        return result(body(post("/api/auth/login"), credentials), 200);
    }

    MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType("application/json").content(json.writeValueAsBytes(value));
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, JsonNode session) {
        return request.header("Authorization", "Bearer " + session.get("accessToken").asText());
    }

    JsonNode result(MockHttpServletRequestBuilder request, int code) throws Exception {
        return json.readTree(api.perform(request).andExpect(status().is(code)).andReturn()
            .getResponse().getContentAsByteArray());
    }
}
