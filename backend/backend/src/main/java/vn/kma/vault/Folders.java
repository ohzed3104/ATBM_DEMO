package vn.kma.vault;

import java.util.List;
import java.util.ArrayDeque;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/folders")
class Folders {
    private final JdbcTemplate db;

    Folders(JdbcTemplate db) { this.db = db; }

    @GetMapping
    List<Folder> list(@AuthenticationPrincipal AuthService.Principal actor) {
        return db.query("SELECT id,parent_id,name FROM folders WHERE owner_id=? AND deleted=FALSE ORDER BY name,id",
            (rs, row) -> new Folder(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)),
            actor.userId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Folder create(@AuthenticationPrincipal AuthService.Principal actor, @RequestBody NewFolder input) {
        String name = input.name() == null ? "" : input.name().strip();
        if (name.isEmpty() || name.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        lockOwner(actor.userId());
        requireOwned(actor.userId(), input.parentId());
        var id = UUID.randomUUID();
        db.update("INSERT INTO folders (id,owner_id,parent_id,name) VALUES (?,?,?,?)",
            id, actor.userId(), input.parentId(), name);
        return new Folder(id, input.parentId(), name);
    }

    void requireOwned(UUID owner, UUID folder) {
        if (folder == null) return;
        boolean present = !db.queryForList("SELECT id FROM folders WHERE id=? AND owner_id=? AND deleted=FALSE",
            folder, owner).isEmpty();
        if (!present) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    void lockOwner(UUID owner) {
        db.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, owner);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        lockOwner(actor.userId());
        requireOwned(actor.userId(), id);
        var pending = new ArrayDeque<UUID>();
        pending.add(id);
        while (!pending.isEmpty()) {
            UUID folder = pending.removeFirst();
            pending.addAll(db.queryForList(
                "SELECT id FROM folders WHERE parent_id=? AND owner_id=? AND deleted=FALSE", UUID.class,
                folder, actor.userId()));
            db.update("UPDATE documents SET deleted=TRUE WHERE folder_id=? AND owner_id=?", folder, actor.userId());
            db.update("UPDATE folders SET deleted=TRUE WHERE id=?", folder);
        }
    }

    record NewFolder(String name, UUID parentId) {}
    record Folder(UUID id, UUID parentId, String name) {}
}
