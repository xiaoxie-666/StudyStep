package app.studystep.course;

import static app.studystep.course.CourseModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class CouponService {
    private static final DefaultRedisScript<Long> THROTTLE = new DefaultRedisScript<>("""
            if redis.call('SET', KEYS[1], '1', 'NX', 'PX', 750) then return 1 end
            return 0
            """, Long.class);
    private static final String COUPONS = """
            SELECT u.*, c.title, NOW(3) AS server_time FROM user_coupon u
            JOIN course c ON u.course_id=c.id WHERE u.user_id=?
            """;
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final StringRedisTemplate redis;

    CouponService(JdbcTemplate db, TransactionTemplate transaction, StringRedisTemplate redis) {
        this.db = db;
        this.transaction = transaction;
        this.redis = redis;
    }

    Claim claim(long activity, long user) {
        if (!takePermit(activity, user)) throw error(HttpStatus.TOO_MANY_REQUESTS, "领取处理中，请查询结果或稍后重试");
        try {
            return transaction.execute(status -> {
                Claim previous = findClaim(activity, user);
                if (previous != null) return previous;
                // The stock row serializes accepted reservations with close and other claim requests.
                if (db.update("""
                        UPDATE coupon_activity SET stock_left=stock_left-1
                        WHERE id=? AND status='OPEN' AND starts_at<=NOW(3) AND ends_at>NOW(3) AND stock_left>0
                        """, activity) == 0) {
                    previous = db.query("""
                            SELECT * FROM coupon_claim WHERE activity_id=? AND user_id=? FOR SHARE
                            """, this::claimRow, activity, user).stream().findFirst().orElse(null);
                    if (previous != null) return previous;
                    throw error(HttpStatus.CONFLICT, "活动未开放、已结束或已领完");
                }
                db.update("INSERT INTO coupon_claim(activity_id,user_id,status) VALUES(?,?,'PENDING')", activity, user);
                Long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
                db.update("INSERT INTO coupon_outbox(claim_id) VALUES(?)", id);
                return findClaim(activity, user);
            });
        } catch (DuplicateKeyException e) {
            Claim existing = findClaim(activity, user);
            if (existing != null) return existing;
            throw e;
        }
    }

    Claim findClaim(long activity, long user) {
        return db.query("SELECT * FROM coupon_claim WHERE activity_id=? AND user_id=?",
                this::claimRow, activity, user).stream().findFirst().orElse(null);
    }

    List<Coupon> myCoupons(long user) {
        return db.query(COUPONS + " ORDER BY u.id DESC", this::couponRow, user);
    }

    Entitlement redeem(long couponId, long user) {
        try {
            return transaction.execute(status -> {
                Coupon coupon = requireCoupon(couponId, user, true);
                if (hasEntitlement(user, coupon.courseId())) return new Entitlement(coupon.courseId(), true);
                if (db.update("""
                        UPDATE user_coupon SET redeemed_at=NOW(3)
                        WHERE id=? AND user_id=? AND redeemed_at IS NULL AND expires_at>NOW(3)
                        """, couponId, user) != 1) {
                    throw error(HttpStatus.CONFLICT, "课券已过期或不可核销");
                }
                db.update("INSERT INTO course_entitlement(user_id,course_id,coupon_id) VALUES(?,?,?)",
                        user, coupon.courseId(), couponId);
                return new Entitlement(coupon.courseId(), true);
            });
        } catch (DuplicateKeyException e) {
            Coupon coupon = requireCoupon(couponId, user, false);
            if (!hasEntitlement(user, coupon.courseId())) throw e;
            return new Entitlement(coupon.courseId(), true);
        }
    }

    void issue(long claimId) {
        transaction.executeWithoutResult(status -> {
            var claims = db.query("SELECT * FROM coupon_claim WHERE id=? FOR UPDATE", this::claimRow, claimId);
            if (claims.isEmpty()) throw new IllegalArgumentException("Unknown coupon claim " + claimId);
            if (!"PENDING".equals(claims.get(0).status())) return;
            db.update("""
                    INSERT INTO user_coupon(claim_id,course_id,user_id,expires_at)
                    SELECT c.id,a.course_id,c.user_id,a.redeem_by
                    FROM coupon_claim c JOIN coupon_activity a ON a.id=c.activity_id WHERE c.id=?
                    """, claimId);
            db.update("UPDATE coupon_claim SET status='ISSUED',issued_at=NOW(3) WHERE id=?", claimId);
        });
    }

    private boolean takePermit(long activity, long user) {
        try {
            Long allowed = redis.execute(THROTTLE, List.of("studystep:claim:rate:" + activity + ":" + user));
            return Long.valueOf(1).equals(allowed);
        } catch (DataAccessException unavailable) {
            // The gateway rate limit and database transaction still apply.
            return true;
        }
    }

    private boolean hasEntitlement(long user, long courseId) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM course_entitlement WHERE user_id=? AND course_id=?)",
                Boolean.class, user, courseId));
    }

    private Coupon requireCoupon(long couponId, long user, boolean locking) {
        return db.query(COUPONS + " AND u.id=?" + (locking ? " FOR UPDATE OF u" : ""),
                this::couponRow, user, couponId).stream().findFirst()
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "课券不存在"));
    }

    private Claim claimRow(ResultSet rs, int index) throws SQLException {
        return new Claim(rs.getLong("id"), rs.getLong("activity_id"), rs.getString("status"),
                rs.getObject("created_at", LocalDateTime.class), rs.getObject("issued_at", LocalDateTime.class));
    }

    private Coupon couponRow(ResultSet rs, int index) throws SQLException {
        LocalDateTime expires = rs.getObject("expires_at", LocalDateTime.class);
        LocalDateTime now = rs.getObject("server_time", LocalDateTime.class);
        String state = rs.getTimestamp("redeemed_at") != null ? "REDEEMED" : expires.isAfter(now) ? "UNUSED" : "EXPIRED";
        return new Coupon(rs.getLong("id"), rs.getLong("course_id"), rs.getString("title"), state, expires);
    }

    private ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
