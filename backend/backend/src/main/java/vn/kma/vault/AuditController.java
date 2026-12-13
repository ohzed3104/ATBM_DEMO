package vn.kma.vault;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class AuditController {
    private final JdbcTemplate db;
    private final Audit audit;

    AuditController(JdbcTemplate db, Audit audit) {
        this.db = db;
        this.audit = audit;
    }

    @GetMapping("/documents/{id}/audit")
    List<Event> document(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        if (db.queryForList("SELECT id FROM documents WHERE id=? AND owner_id=?", UUID.class, id, actor.userId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return events("document_id=? AND owner_id=?", id, actor.userId());
    }

    @GetMapping("/admin/audit")
    List<Event> accounts() {
        return events("document_id IS NULL AND link_id IS NULL AND action IN ('LOGIN','ACCOUNT_LOCK','ACCOUNT_UNLOCK')");
    }

    @GetMapping("/admin/accounts")
    List<Account> list() {
        return db.query("SELECT id,email,role,locked FROM users ORDER BY email LIMIT 200",
            (rs, row) -> new Account(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4)));
    }

    @PatchMapping("/admin/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void lock(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id, @RequestBody Lock body) {
        if (body.locked() == null || actor.userId().equals(id)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (db.update("UPDATE users SET locked=? WHERE id=? AND role='USER'", body.locked(), id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (body.locked()) db.update("UPDATE sessions SET revoked=TRUE WHERE user_id=?", id);
        audit.record(actor.userId(), null, id, null, body.locked() ? "ACCOUNT_LOCK" : "ACCOUNT_UNLOCK", "OK");
    }

    private List<Event> events(String condition, Object... binds) {
        return db.query("""
            SELECT happened_at,actor_id,owner_id,link_id,action,outcome FROM audit_events WHERE
            """ + condition + " ORDER BY happened_at DESC,id DESC LIMIT 200",
            (rs, row) -> new Event(Instant.ofEpochMilli(rs.getLong(1)), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6)), binds);
    }

    record Event(Instant at, UUID actorId, UUID subjectId, UUID linkId, String action, String outcome) {}
    record Account(UUID id, String email, String role, boolean locked) {}
    record Lock(Boolean locked) {}
}
