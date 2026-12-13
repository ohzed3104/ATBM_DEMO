package vn.kma.vault;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class RateLimit {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final boolean trustProxy;

    RateLimit(JdbcTemplate db, TransactionTemplate transactions,
              @Value("${vault.trust-proxy}") boolean trustProxy) {
        this.db = db;
        this.transactions = transactions;
        this.trustProxy = trustProxy;
    }

    String address(HttpServletRequest request) {
        String address = trustProxy ? request.getHeader("X-Client-IP") : request.getRemoteAddr();
        return address == null ? request.getRemoteAddr() : address;
    }

    <T> T within(List<Bucket> buckets, java.util.function.Function<Boolean, T> work) {
        for (Bucket bucket : buckets) {
            try {
                db.update("INSERT INTO rate_limits VALUES (?,0,0)", bucket.key());
            } catch (DuplicateKeyException existing) {
                // Initialization is independent of the enforcement transaction.
            }
        }
        return transactions.execute(tx -> {
            long now = System.currentTimeMillis();
            boolean blocked = false;
            for (Bucket bucket : buckets) {
                State state = db.queryForObject("SELECT window_end,attempts FROM rate_limits WHERE bucket=? FOR UPDATE",
                    (rs, row) -> new State(rs.getLong(1), rs.getInt(2)), bucket.key());
                if (state.end() <= now) {
                    db.update("UPDATE rate_limits SET window_end=?,attempts=0 WHERE bucket=?",
                        now + bucket.durationMillis(), bucket.key());
                } else {
                    blocked |= state.attempts() >= bucket.limit();
                }
            }
            return work.apply(blocked);
        });
    }

    void record(List<Bucket> buckets) {
        for (Bucket bucket : buckets) {
            db.update("UPDATE rate_limits SET attempts=attempts+1 WHERE bucket=?", bucket.key());
        }
    }

    record Bucket(String key, int limit, long durationMillis) {
        static Bucket of(String scope, String subject, int limit, long durationMillis) {
            return new Bucket(scope + "-" + SecretTokens.hash(subject), limit, durationMillis);
        }
    }

    private record State(long end, int attempts) {}
}
