package vn.kma.vault;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService {
    private static final long SESSION_SECONDS = 7 * 24 * 60 * 60;
    private static final long LOGIN_WINDOW = 15 * 60 * 1000;
    private final JdbcTemplate db;
    private final JwtService jwt;
    private final Audit audit;
    private final RateLimit limits;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);
    private final String dummyHash = bcrypt.encode(SecretTokens.newToken());

    AuthService(JdbcTemplate db, JwtService jwt, Audit audit, RateLimit limits) {
        this.db = db;
        this.jwt = jwt;
        this.audit = audit;
        this.limits = limits;
    }

    static String normalizeEmail(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    static boolean validEmail(String value) {
        return value.length() <= 254 && value.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    }

    boolean register(String input, String password) {
        String email = normalizeEmail(input);
        if (!validEmail(email) || password == null || password.length() < 10 || !bcryptLength(password)) {
            return false;
        }
        String hash = bcrypt.encode(password);
        try {
            db.update("INSERT INTO users (id,email,password_hash,role) VALUES (?,?,?,'USER')",
                UUID.randomUUID(), email, hash);
        } catch (DuplicateKeyException existing) {
            // The public response is the same for existing and newly created accounts.
        }
        return true;
    }

    Tokens login(String input, String password, String address) {
        String email = normalizeEmail(input);
        var buckets = List.of(RateLimit.Bucket.of("login-ip", address, 20, LOGIN_WINDOW),
            RateLimit.Bucket.of("login-user", email, 5, LOGIN_WINDOW));
        return limits.within(buckets, blocked -> {
            Account account = account(email);
            if (blocked) {
                audit.record(account == null ? null : account.id(), null, null, null, "LOGIN", "DENIED");
                return null;
            }
            String candidate = password != null && bcryptLength(password) ? password : "";
            boolean matches = bcrypt.matches(candidate, account == null ? dummyHash : account.hash());
            if (!matches || account == null || account.locked()) {
                limits.record(buckets);
                audit.record(account == null ? null : account.id(), null, null, null, "LOGIN", "DENIED");
                return null;
            }
            var session = UUID.randomUUID();
            db.update("INSERT INTO sessions (id,user_id,expires_at) VALUES (?,?,?)", session, account.id(),
                Instant.now().plusSeconds(SESSION_SECONDS).toEpochMilli());
            audit.record(account.id(), null, null, null, "LOGIN", "OK");
            return tokens(account.id(), session);
        });
    }

    @Transactional
    Tokens refresh(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return null;
        String hash = SecretTokens.hash(token);
        UUID session = db.query("SELECT session_id FROM refresh_tokens WHERE token_hash=?",
            (rs, row) -> rs.getObject(1, UUID.class), hash).stream().findFirst().orElse(null);
        if (session == null) return null;
        Session state = db.queryForObject("SELECT user_id,expires_at,revoked FROM sessions WHERE id=? FOR UPDATE",
            (rs, row) -> new Session(rs.getObject(1, UUID.class), rs.getLong(2), rs.getBoolean(3)), session);
        boolean used = Boolean.TRUE.equals(db.queryForObject(
            "SELECT used FROM refresh_tokens WHERE token_hash=?", Boolean.class, hash));
        if (used) {
            revoke(session);
            return null;
        }
        if (state.revoked() || state.expires() <= System.currentTimeMillis() ||
            Boolean.TRUE.equals(db.queryForObject("SELECT locked FROM users WHERE id=?", Boolean.class, state.user()))) {
            return null;
        }
        db.update("UPDATE refresh_tokens SET used=TRUE WHERE token_hash=?", hash);
        return tokens(state.user(), session);
    }

    void revoke(UUID session) {
        db.update("UPDATE sessions SET revoked=TRUE WHERE id=?", session);
    }

    Principal authenticate(String token) {
        JwtService.Claims claims = jwt.verify(token);
        if (claims == null) return null;
        return db.query("""
            SELECT u.role FROM users u JOIN sessions s ON s.user_id=u.id
            WHERE u.id=? AND s.id=? AND u.locked=FALSE AND s.revoked=FALSE AND s.expires_at>?
            """, (rs, row) -> new Principal(claims.userId(), claims.sessionId(), rs.getString(1)),
            claims.userId(), claims.sessionId(), System.currentTimeMillis()).stream().findFirst().orElse(null);
    }

    private Tokens tokens(UUID user, UUID session) {
        String refresh = SecretTokens.newToken();
        db.update("INSERT INTO refresh_tokens (token_hash,session_id) VALUES (?,?)",
            SecretTokens.hash(refresh), session);
        return new Tokens(jwt.issue(user, session, Instant.now().plusSeconds(900)), refresh);
    }

    private Account account(String email) {
        return db.query("SELECT id,password_hash,locked FROM users WHERE email=? FOR UPDATE",
            (rs, row) -> new Account(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3)),
            email).stream().findFirst().orElse(null);
    }

    private static boolean bcryptLength(String password) {
        return password.length() <= 72 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    record Tokens(String accessToken, String refreshToken) {}
    record Principal(UUID userId, UUID sessionId, String role) {}
    private record Account(UUID id, String hash, boolean locked) {}
    private record Session(UUID user, long expires, boolean revoked) {}
}
