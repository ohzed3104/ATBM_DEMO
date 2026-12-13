package vn.kma.vault;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class Sharing {
    private final JdbcTemplate db;
    private final Documents documents;
    private final Folders folders;
    private final Audit audit;
    private final RateLimit limits;

    Sharing(JdbcTemplate db, Documents documents, Folders folders, Audit audit, RateLimit limits) {
        this.db = db;
        this.documents = documents;
        this.folders = folders;
        this.audit = audit;
        this.limits = limits;
    }

    @GetMapping("/documents/{id}/grants")
    List<Grant> grants(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        documents.requireOwner(actor.userId(), id, "SHARE_LIST");
        return db.query("SELECT id,recipient_email,permission FROM document_grants WHERE document_id=? ORDER BY recipient_email",
            (rs, row) -> new Grant(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)), id);
    }

    @PostMapping("/documents/{id}/grants")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    void grant(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id, @RequestBody GrantInput input) {
        folders.lockOwner(actor.userId());
        documents.requireOwner(actor.userId(), id, "SHARE_ACCOUNT");
        String email = AuthService.normalizeEmail(input.email());
        if (!AuthService.validEmail(email)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String permission = permission(input.permission());
        UUID recipient = db.queryForList("SELECT id FROM users WHERE email=? AND role='USER'", UUID.class, email)
            .stream().findFirst().orElse(null);
        int updated = db.update("UPDATE document_grants SET recipient_id=?,permission=? WHERE document_id=? AND recipient_email=?",
            recipient, permission, id, email);
        if (updated == 0) {
            db.update("INSERT INTO document_grants (id,document_id,recipient_email,recipient_id,permission) VALUES (?,?,?,?,?)",
                UUID.randomUUID(), id, email, recipient, permission);
        }
        audit.record(actor.userId(), id, actor.userId(), null, "SHARE_ACCOUNT", "OK");
    }

    @DeleteMapping("/documents/{id}/grants/{grantId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void revokeGrant(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id,
                     @PathVariable UUID grantId) {
        folders.lockOwner(actor.userId());
        documents.requireOwner(actor.userId(), id, "REVOKE_ACCOUNT");
        if (db.update("DELETE FROM document_grants WHERE id=? AND document_id=?", grantId, id) > 0) {
            audit.record(actor.userId(), id, actor.userId(), null, "REVOKE_ACCOUNT", "OK");
        }
    }

    @GetMapping("/documents/{id}/links")
    List<LinkSummary> links(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        documents.requireOwner(actor.userId(), id, "SHARE_LIST");
        return db.query("""
            SELECT id,permission,expires_at,revoked FROM share_links WHERE document_id=? ORDER BY expires_at DESC
            """, (rs, row) -> new LinkSummary(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getLong(3), rs.getBoolean(4)), id);
    }

    @PostMapping("/documents/{id}/links")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    NewLink createLink(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id,
                       @RequestBody LinkInput input) {
        folders.lockOwner(actor.userId());
        documents.requireOwner(actor.userId(), id, "SHARE_LINK");
        String permission = permission(input.permission());
        if (input.minutes() < 1 || input.minutes() > 7 * 24 * 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String token = SecretTokens.newToken();
        UUID link = UUID.randomUUID();
        long expires = Instant.now().plusSeconds(input.minutes() * 60L).toEpochMilli();
        db.update("INSERT INTO share_links (id,document_id,token_hash,permission,expires_at) VALUES (?,?,?,?,?)",
            link, id, SecretTokens.hash(token), permission, expires);
        audit.record(actor.userId(), id, actor.userId(), link, "SHARE_LINK", "OK");
        return new NewLink(link, token, permission, expires);
    }

    @DeleteMapping("/documents/{id}/links/{linkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void revokeLink(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id,
                    @PathVariable UUID linkId) {
        folders.lockOwner(actor.userId());
        documents.requireOwner(actor.userId(), id, "REVOKE_LINK");
        if (db.update("UPDATE share_links SET revoked=TRUE WHERE id=? AND document_id=? AND revoked=FALSE", linkId, id) > 0) {
            audit.record(actor.userId(), id, actor.userId(), linkId, "REVOKE_LINK", "OK");
        }
    }

    @PostMapping("/shared/detail")
    LinkDocument detail(@RequestBody LinkToken input, HttpServletRequest request) {
        var access = authorizedLink(input.token(), request, "VIEW");
        var item = access.document();
        audit.record(null, item.id(), item.ownerId(), access.link().id(), "VIEW", "OK");
        return new LinkDocument(item.name(), item.size(), access.link().permission());
    }

    @PostMapping("/shared/content")
    ResponseEntity<byte[]> download(@RequestBody LinkToken input, HttpServletRequest request) {
        var access = authorizedLink(input.token(), request, "DOWNLOAD");
        return documents.content(access.document(), null, access.link().id());
    }

    @PostMapping("/shared/preview")
    ResponseEntity<Documents.TextPreview> preview(@RequestBody LinkToken input, HttpServletRequest request) {
        var access = authorizedLink(input.token(), request, "PREVIEW");
        return documents.preview(access.document(), null, access.link().id());
    }

    private Access authorizedLink(String token, HttpServletRequest request, String action) {
        var buckets = List.of(RateLimit.Bucket.of("share-ip", limits.address(request), 30, 60_000));
        boolean allowed = Boolean.TRUE.equals(limits.within(buckets, blocked -> {
            if (blocked) return false;
            limits.record(buckets);
            return true;
        }));
        Link link = token != null && token.matches("[A-Za-z0-9_-]{43}") ? lookup(SecretTokens.hash(token)) : null;
        if (!allowed) {
            if (link != null) audit.record(null, link.document(), link.owner(), link.id(), action, "THROTTLED");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        var document = link == null ? null : documents.find(link.document());
        if (document == null || link.revoked() || link.expires() <= System.currentTimeMillis() ||
            (action.equals("DOWNLOAD") && !link.permission().equals("DOWNLOAD"))) {
            if (link != null) audit.record(null, link.document(), link.owner(), link.id(), action, "DENIED");
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return new Access(link, document);
    }

    private Link lookup(String tokenHash) {
        return db.query("""
            SELECT s.id,s.document_id,d.owner_id,s.expires_at,s.revoked,s.permission
            FROM share_links s JOIN documents d ON s.document_id=d.id WHERE s.token_hash=?
            """, (rs, row) -> new Link(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getLong(4), rs.getBoolean(5), rs.getString(6)),
            tokenHash).stream().findFirst().orElse(null);
    }

    private String permission(String value) {
        if (!"VIEW".equals(value) && !"DOWNLOAD".equals(value)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return value;
    }

    record Grant(UUID id, String email, String permission) {}
    record GrantInput(String email, String permission) {}
    record LinkInput(String permission, int minutes) {}
    record LinkToken(String token) {}
    record LinkSummary(UUID id, String permission, long expiresAt, boolean revoked) {}
    record NewLink(UUID id, String token, String permission, long expiresAt) {}
    record LinkDocument(String name, long size, String permission) {}
    private record Link(UUID id, UUID document, UUID owner, long expires, boolean revoked, String permission) {}
    private record Access(Link link, Documents.Item document) {}
}
