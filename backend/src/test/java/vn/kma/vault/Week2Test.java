package vn.kma.vault;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Week2Test extends ApiTestSupport {
    @Autowired JwtService jwt;

    @Test void accountFolderRefreshAndLogout() throws Exception {
        var original = account(email());
        var root = result(as(body(post("/api/folders"), Map.of("name", "Kho")), original), 201);
        result(as(body(post("/api/folders"), Map.of("name", "Con", "parentId", root.get("id").asText())), original), 201);
        api.perform(as(get("/api/folders"), original)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));
        var refresh = result(body(post("/api/auth/refresh"), Map.of("refreshToken", original.get("refreshToken").asText())), 200);
        assertThat(refresh.get("refreshToken")).isNotEqualTo(original.get("refreshToken"));
        api.perform(as(post("/api/auth/logout"), refresh)).andExpect(status().isNoContent());
        api.perform(as(get("/api/folders"), refresh)).andExpect(status().isUnauthorized());
    }

    @Test void refreshReplayRevokesWholeSessionEvenWhenTwoRequestsRace() throws Exception {
        var original = account(email());
        var refresh = Map.of("refreshToken", original.get("refreshToken").asText());
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> request = () -> api.perform(body(post("/api/auth/refresh"), refresh))
                .andReturn().getResponse().getStatus();
            var attempts = pool.invokeAll(List.of(request, request));
            assertThat(List.of(attempts.get(0).get(), attempts.get(1).get())).containsExactlyInAnyOrder(200, 401);
            api.perform(as(get("/api/folders"), original)).andExpect(status().isUnauthorized());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void rejectsExpiredModifiedAndUnsignedJwt() throws Exception {
        var session = account(email());
        String token = session.get("accessToken").asText();
        String[] segments = token.split("\\.");
        String tampered = segments[0] + "." + segments[1] + "." +
            (segments[2].charAt(0) == 'A' ? 'B' : 'A') + segments[2].substring(1);
        var claims = jwt.verify(token);
        String expired = jwt.issue(claims.userId(), claims.sessionId(), Instant.now().minusSeconds(10));
        String unsigned = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes())
            + "." + segments[1] + ".";
        for (String rejected : List.of(tampered, expired, unsigned)) {
            api.perform(get("/api/folders").header("Authorization", "Bearer " + rejected))
                .andExpect(status().isUnauthorized());
        }
    }

    @Test void distinguishesNeitherUnknownNorLockedAccountsAndAuditsLogin() throws Exception {
        String known = email();
        var session = account(known);
        String wrong = "not-the-right-password";
        var unknown = result(body(post("/api/auth/login"), Map.of("email", email(), "password", wrong)), 401);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(result(body(post("/api/auth/login"), Map.of("email", known, "password", wrong)), 401))
                .isEqualTo(unknown);
        }
        assertThat(result(body(post("/api/auth/login"), Map.of("email", known, "password", "Demo-test-password")), 401))
            .isEqualTo(unknown);
        var id = jwt.verify(session.get("accessToken").asText()).userId();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events WHERE actor_id=? AND action='LOGIN'",
            Integer.class, id)).isEqualTo(7);
    }

    @Test void rateLimitsByIpAcrossAccountsAndAllowsLoginAfterTheWindow() throws Exception {
        String address = "192.0.2.88";
        String registered = email();
        account(registered);
        String bucket = RateLimit.Bucket.of("login-ip", address, 20, 900_000).key();
        db.update("INSERT INTO rate_limits VALUES (?,?,?)", bucket, System.currentTimeMillis() + 60_000, 19);
        var incorrect = body(post("/api/auth/login"), Map.of("email", email(), "password", "wrong-password"));
        var correct = Map.of("email", registered, "password", "Demo-test-password");
        api.perform(incorrect.with(request -> { request.setRemoteAddr(address); return request; }))
            .andExpect(status().isUnauthorized());
        api.perform(body(post("/api/auth/login"), correct)
            .with(request -> { request.setRemoteAddr(address); return request; })).andExpect(status().isUnauthorized());
        db.update("UPDATE rate_limits SET window_end=0 WHERE bucket=?", bucket);
        api.perform(body(post("/api/auth/login"), correct)
            .with(request -> { request.setRemoteAddr(address); return request; })).andExpect(status().isOk());
    }
}
