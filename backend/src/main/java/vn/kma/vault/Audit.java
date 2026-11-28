package vn.kma.vault;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class Audit {
    private final JdbcTemplate db;

    Audit(JdbcTemplate db) { this.db = db; }

    void record(UUID actor, UUID document, UUID owner, UUID link, String action, String outcome) {
        db.update("""
            INSERT INTO audit_events (id,happened_at,actor_id,document_id,owner_id,link_id,action,outcome)
            VALUES (?,?,?,?,?,?,?,?)
            """, UUID.randomUUID(), System.currentTimeMillis(), actor, document, owner, link, action, outcome);
    }
}
