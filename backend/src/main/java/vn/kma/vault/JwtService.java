package vn.kma.vault;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class JwtService {
    private static final String ISSUER = "kma-vault";
    private static final String AUDIENCE = "kma-vault-api";
    private final byte[] key;

    JwtService(@Value("${vault.jwt-secret}") String secret) {
        this.key = SecretTokens.key(secret);
    }

    String issue(UUID user, UUID session, Instant expires) {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE)
            .subject(user.toString()).claim("sid", session.toString())
            .issueTime(new Date()).expirationTime(Date.from(expires)).build();
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            jwt.sign(new MACSigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    Claims verify(String encoded) {
        if (encoded.length() > 2048) return null;
        try {
            var jwt = SignedJWT.parse(encoded);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) ||
                !jwt.verify(new MACVerifier(key))) return null;
            var claims = jwt.getJWTClaimsSet();
            if (!ISSUER.equals(claims.getIssuer()) || !List.of(AUDIENCE).equals(claims.getAudience()) ||
                claims.getExpirationTime() == null || !claims.getExpirationTime().toInstant().isAfter(Instant.now())) {
                return null;
            }
            return new Claims(UUID.fromString(claims.getSubject()),
                UUID.fromString(claims.getStringClaim("sid")));
        } catch (ParseException | JOSEException | IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    record Claims(UUID userId, UUID sessionId) {}
}
