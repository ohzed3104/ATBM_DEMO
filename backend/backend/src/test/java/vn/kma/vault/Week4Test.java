package vn.kma.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Week4Test extends ApiTestSupport {
    @Test void textPreviewChecksPermissionsAndRecordsAnonymousAccess() throws Exception {
        var owner = account(email());
        String readerEmail = email();
        var reader = account(readerEmail);
        String text = "Tài liệu thử nghiệm";
        String id = result(as(multipart("/api/documents").file(new MockMultipartFile("file", "preview.txt",
            "text/plain", text.getBytes(java.nio.charset.StandardCharsets.UTF_8))), owner), 201)
            .get("id").asText();
        api.perform(as(get("/api/documents/{id}/preview", id), reader)).andExpect(status().isNotFound());
        grant(owner, id, readerEmail, "VIEW");
        api.perform(as(get("/api/documents/{id}/preview", id), reader)).andExpect(status().isOk())
            .andExpect(jsonPath("$.text").value(text));
        api.perform(as(get("/api/documents/{id}/content", id), reader)).andExpect(status().isNotFound());

        var link = newLink(owner, id, "VIEW");
        api.perform(body(post("/api/shared/preview"), token(link))).andExpect(status().isOk())
            .andExpect(jsonPath("$.text").value(text));
        api.perform(body(post("/api/shared/content"), token(link))).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents/{id}/audit", id), owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.action == 'PREVIEW')].linkId")
                .value(org.hamcrest.Matchers.hasItem(link.get("id").asText())));
        api.perform(as(delete("/api/documents/{id}/links/{linkId}", id, link.get("id").asText()), owner))
            .andExpect(status().isNoContent());
        api.perform(body(post("/api/shared/preview"), token(link))).andExpect(status().isNotFound());
    }

    @Test void anonymousLinksEnforcePermissionExpirationAndRevocation() throws Exception {
        var owner = account(email());
        String id = upload(owner);
        var link = newLink(owner, id, "VIEW");
        var payload = token(link);
        var info = result(body(post("/api/shared/detail"), payload), 200);
        assertThat(info.get("name").asText()).isEqualTo("share.txt");
        api.perform(body(post("/api/shared/content"), payload)).andExpect(status().isNotFound())
            .andExpect(header().doesNotExist("Content-Disposition"));
        assertThat(db.queryForObject("SELECT token_hash FROM share_links WHERE id=?", String.class,
            UUID.fromString(link.get("id").asText()))).isEqualTo(SecretTokens.hash(link.get("token").asText()));

        var downloadable = newLink(owner, id, "DOWNLOAD");
        api.perform(body(post("/api/shared/content"), token(downloadable)))
            .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{8, 13, 21}));
        api.perform(as(delete("/api/documents/{id}/links/{link}", id, downloadable.get("id").asText()), owner))
            .andExpect(status().isNoContent());
        api.perform(body(post("/api/shared/detail"), token(downloadable))).andExpect(status().isNotFound());
        api.perform(body(post("/api/shared/content"), token(downloadable))).andExpect(status().isNotFound());

        var expired = newLink(owner, id, "DOWNLOAD");
        db.update("UPDATE share_links SET expires_at=? WHERE id=?", System.currentTimeMillis() - 1,
            UUID.fromString(expired.get("id").asText()));
        api.perform(body(post("/api/shared/detail"), token(expired))).andExpect(status().isNotFound());
        api.perform(body(post("/api/shared/content"), token(expired))).andExpect(status().isNotFound());

        api.perform(as(get("/api/documents/{id}/audit", id), owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.action == 'DOWNLOAD' && @.outcome == 'OK')].linkId")
                .value(org.hamcrest.Matchers.hasItem(downloadable.get("id").asText())));
    }

    @Test void emailGrantDoesNotRevealExistenceAndCanBeUpgradedAndRevoked() throws Exception {
        var owner = account(email());
        String receivedEmail = email();
        var recipient = account(receivedEmail);
        String id = upload(owner);
        grant(owner, id, email(), "VIEW");
        grant(owner, id, receivedEmail, "VIEW");
        api.perform(as(get("/api/documents/{id}", id), recipient)).andExpect(status().isOk())
            .andExpect(jsonPath("$.permission").value("VIEW"));
        api.perform(as(get("/api/documents/shared"), recipient)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(id));
        api.perform(as(get("/api/documents").param("query", "share"), recipient)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(id));
        api.perform(as(get("/api/documents/{id}/content", id), recipient)).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents/{id}/audit", id), recipient)).andExpect(status().isNotFound());
        grant(owner, id, receivedEmail, "DOWNLOAD");
        api.perform(as(get("/api/documents/{id}/content", id), recipient)).andExpect(status().isOk());
        api.perform(as(body(post("/api/documents/{id}/links", id), Map.of("permission", "VIEW", "minutes", 1)), recipient))
            .andExpect(status().isNotFound());
        var grants = result(as(get("/api/documents/{id}/grants", id), owner), 200);
        String grantId = null;
        for (JsonNode grant : grants) {
            if (grant.get("email").asText().equals(receivedEmail)) grantId = grant.get("id").asText();
        }
        assertThat(grantId).isNotNull();
        api.perform(as(delete("/api/documents/{id}/grants/{grantId}", id, grantId), owner)).andExpect(status().isNoContent());
        api.perform(as(get("/api/documents/{id}", id), recipient)).andExpect(status().isNotFound());
    }

    @Test void adminAuditOnlyShowsAccountEventsAndAccessIsRevokedWithFolderDeletion() throws Exception {
        var owner = account(email());
        String administratorEmail = email();
        var admin = account(administratorEmail);
        db.update("UPDATE users SET role='ADMIN' WHERE email=?", administratorEmail);
        String id = upload(owner);
        grant(owner, id, administratorEmail, "DOWNLOAD");
        api.perform(as(get("/api/documents/{id}", id), admin)).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents/{id}/audit", id), admin)).andExpect(status().isNotFound());
        api.perform(as(get("/api/admin/audit"), owner)).andExpect(status().isForbidden());
        var userId = db.queryForObject("SELECT owner_id FROM documents WHERE id=?", UUID.class, UUID.fromString(id));
        api.perform(as(body(patch("/api/admin/accounts/{id}", userId), Map.of("locked", true)), admin))
            .andExpect(status().isNoContent());
        api.perform(as(get("/api/folders"), owner)).andExpect(status().isUnauthorized());
        var events = result(as(get("/api/admin/audit"), admin), 200);
        assertThat(events.toString()).contains("ACCOUNT_LOCK", "LOGIN").doesNotContain("SHARE_ACCOUNT", "UPLOAD");

        var second = account(email());
        var folder = result(as(body(post("/api/folders"), Map.of("name", "Tree")), second), 201).get("id").asText();
        String document = result(as(multipart("/api/documents").file(new MockMultipartFile("file", "inside.txt",
            "text/plain", new byte[]{1})).param("folderId", folder), second), 201).get("id").asText();
        var link = newLink(second, document, "DOWNLOAD");
        api.perform(as(delete("/api/folders/{id}", folder), second)).andExpect(status().isNoContent());
        api.perform(body(post("/api/shared/content"), token(link))).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents/{id}/audit", document), second)).andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.action == 'SHARE_LINK')].linkId")
                .value(org.hamcrest.Matchers.hasItem(link.get("id").asText())));
    }

    @Test void shareRateIsLimitedEvenForUnknownTokens() throws Exception {
        for (int request = 0; request < 31; request++) {
            int expected = request == 30 ? 429 : 404;
            api.perform(body(post("/api/shared/detail"), Map.of("token", SecretTokens.newToken()))
                .with(req -> { req.setRemoteAddr("192.0.2.10"); return req; })).andExpect(status().is(expected));
        }
    }

    private String upload(JsonNode actor) throws Exception {
        return result(as(multipart("/api/documents").file(new MockMultipartFile("file", "share.txt",
            "text/plain", new byte[]{8, 13, 21})), actor), 201).get("id").asText();
    }

    private JsonNode newLink(JsonNode owner, String id, String permission) throws Exception {
        return result(as(body(post("/api/documents/{id}/links", id),
            Map.of("permission", permission, "minutes", 60)), owner), 201);
    }

    private Map<String, String> token(JsonNode link) {
        return Map.of("token", link.get("token").asText());
    }

    private void grant(JsonNode owner, String id, String email, String permission) throws Exception {
        api.perform(as(body(post("/api/documents/{id}/grants", id), Map.of("email", email, "permission", permission)), owner))
            .andExpect(status().isAccepted()).andExpect(content().string(""));
    }
}
