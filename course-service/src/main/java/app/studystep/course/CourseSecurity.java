package app.studystep.course;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class CourseSecurity {
    private final io.jsonwebtoken.JwtParser parser;
    private final byte[] internalKey;

    CourseSecurity(@Value("${studystep.jwt-secret}") String secret,
                   @Value("${studystep.internal-key}") String internalKey) {
        parser = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).build();
        if (internalKey.length() < 24) throw new IllegalArgumentException("INTERNAL_KEY is too short");
        this.internalKey = internalKey.getBytes(StandardCharsets.UTF_8);
    }

    long student(String authorization) {
        return require(authorization, Set.of("STUDENT"));
    }

    long staff(String authorization) {
        return require(authorization, Set.of("TEACHER", "ADMIN"));
    }

    void requireInternal(String supplied) {
        if (supplied == null || !MessageDigest.isEqual(internalKey, supplied.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "服务身份无效");
        }
    }

    private long require(String authorization, Set<String> roles) {
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                var claims = parser.parseSignedClaims(authorization.substring(7)).getPayload();
                var userId = claims.get("uid", Number.class);
                var role = claims.get("role", String.class);
                if (userId != null && userId.longValue() > 0 && claims.getExpiration() != null && role != null) {
                    if (roles.contains(role)) return userId.longValue();
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "没有访问权限");
                }
            } catch (JwtException | IllegalArgumentException ignored) {
                // An invalid token is handled by the same response as an absent token.
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
    }
}
