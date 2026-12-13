package vn.kma.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Week3Test extends ApiTestSupport {
    @Autowired EncryptedFiles files;

    @Test void ownersDownloadIdenticalBytesAndOtherAccountsCannotReadById() throws Exception {
        var owner = account(email());
        var other = account(email());
        byte[] original = {4, 8, 15, 16, 23, 42};
        UUID id = upload(owner, "kma.txt", original);
        assertThat(Files.readAllBytes(files.path(id))).isNotEqualTo(original);
        byte[] downloaded = api.perform(as(get("/api/documents/{id}/content", id), owner))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "application/octet-stream"))
            .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
            .andReturn().getResponse().getContentAsByteArray();
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        assertThat(digest.digest(downloaded)).isEqualTo(digest.digest(original));
        api.perform(as(get("/api/documents/{id}", id), other)).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents/{id}/content", id), other)).andExpect(status().isNotFound());
        api.perform(as(get("/api/documents").param("query", "kma"), other))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void ciphertextAndTagCorruptionReturnNoFile() throws Exception {
        var owner = account(email());
        UUID id = upload(owner, "tamper.txt", new byte[]{1, 2, 3});
        var path = files.path(id);
        byte[] ciphertext = Files.readAllBytes(path);
        for (int offset : new int[]{0, ciphertext.length - 1}) {
            byte[] changed = Arrays.copyOf(ciphertext, ciphertext.length);
            changed[offset] ^= 1;
            Files.write(path, changed);
            api.perform(as(get("/api/documents/{id}/content", id), owner)).andExpect(status().isConflict())
                .andExpect(header().doesNotExist("Content-Disposition")).andExpect(content().string(""));
        }
    }

    @Test void copyingCiphertextAndEnvelopeFromAnotherDocumentFailsAadVerification() throws Exception {
        var owner = account(email());
        UUID a = upload(owner, "a.txt", new byte[]{1, 2, 3});
        UUID b = upload(owner, "b.txt", new byte[]{4, 5, 6});
        Files.write(files.path(b), Files.readAllBytes(files.path(a)));
        api.perform(as(get("/api/documents/{id}/content", b), owner)).andExpect(status().isConflict());
        var source = db.queryForMap("SELECT key_id,wrapped_key,key_nonce,content_nonce FROM documents WHERE id=?", a);
        db.update("UPDATE documents SET key_id=?,wrapped_key=?,key_nonce=?,content_nonce=? WHERE id=?",
            source.get("key_id"), source.get("wrapped_key"), source.get("key_nonce"), source.get("content_nonce"), b);
        api.perform(as(get("/api/documents/{id}/content", b), owner)).andExpect(status().isConflict())
            .andExpect(header().doesNotExist("Content-Disposition")).andExpect(content().string(""));
    }

    @Test void validatesNamesAndRecursivelySoftDeletesDocuments() throws Exception {
        var owner = account(email());
        api.perform(as(multipart("/api/documents").file(new MockMultipartFile("file", "../escape", "text/plain",
            new byte[]{1})), owner)).andExpect(status().isBadRequest());
        var parent = result(as(body(post("/api/folders"), Map.of("name", "parent")), owner), 201).get("id").asText();
        var child = result(as(body(post("/api/folders"), Map.of("name", "child", "parentId", parent)), owner), 201)
            .get("id").asText();
        var document = result(as(multipart("/api/documents").file(new MockMultipartFile("file", "secret.txt",
            "text/plain", new byte[]{1})).param("folderId", child), owner), 201).get("id").asText();
        api.perform(as(delete("/api/folders/{id}", parent), owner)).andExpect(status().isNoContent());
        api.perform(as(get("/api/documents/{id}/content", document), owner)).andExpect(status().isNotFound());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM audit_events WHERE document_id=? AND action='UPLOAD'",
            Integer.class, UUID.fromString(document))).isEqualTo(1);
    }

    private UUID upload(JsonNode owner, String name, byte[] bytes) throws Exception {
        var request = multipart("/api/documents").file(new MockMultipartFile("file", name, "text/plain", bytes));
        return UUID.fromString(result(as(request, owner), 201).get("id").asText());
    }
}
