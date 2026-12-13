package vn.kma.vault;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/documents")
class Documents {
    private final JdbcTemplate db;
    private final Folders folders;
    private final EncryptedFiles files;
    private final Audit audit;

    Documents(JdbcTemplate db, Folders folders, EncryptedFiles files, Audit audit) {
        this.db = db;
        this.folders = folders;
        this.files = files;
        this.audit = audit;
    }

    @GetMapping
    List<Item> list(@AuthenticationPrincipal AuthService.Principal actor,
                    @RequestParam(required = false) UUID folderId,
                    @RequestParam(required = false) String query) {
        folders.requireOwned(actor.userId(), folderId);
        String term = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (term.length() > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String filter = !term.isEmpty() ? " AND (d.owner_id=? OR g.recipient_id=?) AND POSITION(? IN LOWER(d.name)) > 0"
            : folderId == null ? " AND d.owner_id=? AND d.folder_id IS NULL" : " AND d.owner_id=? AND d.folder_id=?";
        UUID recipient = "ADMIN".equals(actor.role()) ? null : actor.userId();
        Object[] parameters = !term.isEmpty() ? new Object[]{recipient, actor.userId(), recipient, term}
            : folderId == null ? new Object[]{recipient, actor.userId()} : new Object[]{recipient, actor.userId(), folderId};
        return db.query("""
            SELECT d.id,d.owner_id,d.folder_id,d.name,d.size_bytes,g.permission FROM documents d
            LEFT JOIN document_grants g ON g.document_id=d.id AND g.recipient_id=?
            WHERE d.deleted=FALSE
            """ + filter + " ORDER BY d.name,d.id",
            (rs, row) -> item(rs, rs.getObject("owner_id", UUID.class).equals(actor.userId())
                ? "OWNER" : rs.getString("permission")), parameters);
    }

    @GetMapping("/shared")
    List<Item> shared(@AuthenticationPrincipal AuthService.Principal actor) {
        if ("ADMIN".equals(actor.role())) return List.of();
        return db.query("""
            SELECT d.id,d.owner_id,d.folder_id,d.name,d.size_bytes,g.permission FROM documents d
            JOIN document_grants g ON g.document_id=d.id
            WHERE d.deleted=FALSE AND g.recipient_id=? AND d.owner_id<>? ORDER BY d.name,d.id
            """, (rs, row) -> item(rs, rs.getString("permission")), actor.userId(), actor.userId());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Item upload(@AuthenticationPrincipal AuthService.Principal actor,
                @RequestParam(required = false) UUID folderId, @RequestPart MultipartFile file) {
        if (file.getSize() > EncryptedFiles.MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        String name = fileName(file.getOriginalFilename());
        folders.lockOwner(actor.userId());
        folders.requireOwned(actor.userId(), folderId);
        UUID id = UUID.randomUUID();
        try {
            var envelope = files.write(id, file.getBytes());
            db.update("""
                INSERT INTO documents (id,owner_id,folder_id,name,size_bytes,key_id,wrapped_key,key_nonce,content_nonce)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, id, actor.userId(), folderId, name, file.getSize(), envelope.keyId(), envelope.wrappedKey(),
                envelope.keyNonce(), envelope.contentNonce());
            audit.record(actor.userId(), id, actor.userId(), null, "UPLOAD", "OK");
        } catch (GeneralSecurityException | IOException failure) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        return new Item(id, actor.userId(), folderId, name, file.getSize(), "OWNER");
    }

    @GetMapping("/{id}")
    Item detail(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        Item item = requireAccess(actor, id, "VIEW");
        audit.record(actor.userId(), id, item.ownerId(), null, "VIEW", "OK");
        return item;
    }

    @GetMapping("/{id}/content")
    ResponseEntity<byte[]> download(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        Item item = requireAccess(actor, id, "DOWNLOAD");
        return content(item, actor.userId(), null);
    }

    @PatchMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void update(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id,
                @RequestBody Update update) {
        folders.lockOwner(actor.userId());
        requireOwner(actor.userId(), id, "UPDATE");
        folders.requireOwned(actor.userId(), update.folderId());
        db.update("UPDATE documents SET name=?,folder_id=? WHERE id=?", fileName(update.name()), update.folderId(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        folders.lockOwner(actor.userId());
        requireOwner(actor.userId(), id, "DELETE");
        db.update("UPDATE documents SET deleted=TRUE WHERE id=?", id);
        audit.record(actor.userId(), id, actor.userId(), null, "DELETE", "OK");
    }

    Item find(UUID id) {
        return db.query("""
            SELECT id,owner_id,folder_id,name,size_bytes FROM documents WHERE id=? AND deleted=FALSE
            """, (rs, row) -> item(rs, "OWNER"), id).stream().findFirst().orElse(null);
    }

    Item requireOwner(UUID actor, UUID id, String action) {
        Item item = find(id);
        if (item == null || !item.ownerId().equals(actor)) {
            audit.record(actor, id, item == null ? null : item.ownerId(), null, action, "DENIED");
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return item;
    }

    private Item requireAccess(AuthService.Principal actor, UUID id, String action) {
        Item item = find(id);
        if (item != null) {
            if (item.ownerId().equals(actor.userId())) return item;
            if (!"ADMIN".equals(actor.role())) {
                String permission = db.queryForList("SELECT permission FROM document_grants WHERE document_id=? AND recipient_id=?",
                    String.class, id, actor.userId()).stream().findFirst().orElse(null);
                if (permission != null && (!action.equals("DOWNLOAD") || permission.equals("DOWNLOAD"))) {
                    return new Item(item.id(), item.ownerId(), null, item.name(), item.size(), permission);
                }
            }
        }
        audit.record(actor.userId(), id, item == null ? null : item.ownerId(), null, action, "DENIED");
        throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    ResponseEntity<byte[]> content(Item item, UUID actor, UUID link) {
        byte[] content = verifiedBytes(item, actor, link, "DOWNLOAD");
        audit.record(actor, item.id(), item.ownerId(), link, "DOWNLOAD", "OK");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(item.name(), StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.noStore()).body(content);
    }

    @GetMapping("/{id}/preview")
    ResponseEntity<TextPreview> preview(@AuthenticationPrincipal AuthService.Principal actor, @PathVariable UUID id) {
        return preview(requireAccess(actor, id, "PREVIEW"), actor.userId(), null);
    }

    ResponseEntity<TextPreview> preview(Item item, UUID actor, UUID link) {
        if (!item.name().toLowerCase(Locale.ROOT).endsWith(".txt") || item.size() > 256 * 1024) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        byte[] bytes = verifiedBytes(item, actor, link, "PREVIEW");
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            audit.record(actor, item.id(), item.ownerId(), link, "PREVIEW", "OK");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new TextPreview(text));
        } catch (java.nio.charset.CharacterCodingException invalidText) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
    }

    private byte[] verifiedBytes(Item item, UUID actor, UUID link, String action) {
        UUID id = item.id();
        var envelope = db.queryForObject("SELECT key_id,wrapped_key,key_nonce,content_nonce FROM documents WHERE id=?",
            (rs, row) -> new EncryptedFiles.Envelope(rs.getString(1), rs.getBytes(2), rs.getBytes(3), rs.getBytes(4)), id);
        try {
            return files.read(id, item.size(), envelope);
        } catch (IOException | GeneralSecurityException failure) {
            audit.record(actor, id, item.ownerId(), link, action, "INTEGRITY_ERROR");
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    private static Item item(java.sql.ResultSet rs, String permission) throws java.sql.SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
            "OWNER".equals(permission) ? rs.getObject("folder_id", UUID.class) : null,
            rs.getString("name"), rs.getLong("size_bytes"), permission);
    }

    private static String fileName(String input) {
        if (input == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String name = input.strip();
        if (name.isEmpty() || name.length() > 200 || name.equals(".") || name.equals("..") ||
            name.contains("/") || name.contains("\\") || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return name;
    }

    record Item(UUID id, UUID ownerId, UUID folderId, String name, long size, String permission) {}
    record Update(String name, UUID folderId) {}
    record TextPreview(String text) {}
}
