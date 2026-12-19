package app.studystep.course;

import static app.studystep.course.CourseModels.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Service
class CourseCatalog {
    private static final String SUMMARY = "SELECT id, title, category, summary FROM course";
    private static final String ACTIVITIES = """
            SELECT a.*, c.title AS course_title, NOW(3) AS server_time,
                   (SELECT COUNT(*) FROM coupon_claim WHERE activity_id = a.id AND status = 'PENDING') AS pending,
                   (SELECT COUNT(*) FROM coupon_claim WHERE activity_id = a.id AND status = 'ISSUED') AS issued
            FROM coupon_activity a JOIN course c ON a.course_id = c.id
            """;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final RedissonClient locks;
    private final ObjectMapper json;
    private final org.slf4j.Logger log = LoggerFactory.getLogger(CourseCatalog.class);

    CourseCatalog(JdbcTemplate db, StringRedisTemplate redis, RedissonClient locks, ObjectMapper json) {
        this.db = db;
        this.redis = redis;
        this.locks = locks;
        this.json = json;
    }

    List<Course> courses(Long owner) {
        if (owner == null) return db.query(SUMMARY + " ORDER BY id", this::course);
        return db.query(SUMMARY + " WHERE id IN (SELECT course_id FROM course_entitlement WHERE user_id = ?) ORDER BY id",
                this::course, owner);
    }

    Detail detail(long courseId, long owner) {
        Course course = summary(courseId);
        String lesson = db.query("""
                SELECT c.lesson FROM course c JOIN course_entitlement e ON c.id = e.course_id
                WHERE c.id = ? AND e.user_id = ?
                """, (rs, i) -> rs.getString(1), courseId, owner).stream().findFirst().orElse(null);
        return new Detail(course, lesson != null, lesson, activities(courseId));
    }

    List<Activity> activities(Long courseId) {
        if (courseId == null) return db.query(ACTIVITIES + " ORDER BY a.id DESC", this::activity);
        return db.query(ACTIVITIES + " WHERE a.course_id = ? ORDER BY a.id DESC", this::activity, courseId);
    }

    boolean unlocked(long courseId, long owner) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM course_entitlement WHERE user_id = ? AND course_id = ?)",
                Boolean.class, owner, courseId));
    }

    @Transactional
    Course edit(Long id, CourseInput input) {
        if (id == null) {
            db.update("INSERT INTO course(title,category,summary,lesson) VALUES(?,?,?,?)",
                    input.title(), input.category(), input.summary(), input.lesson());
            id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        } else {
            requireCourse(id);
            db.update("UPDATE course SET title=?,category=?,summary=?,lesson=? WHERE id=?",
                    input.title(), input.category(), input.summary(), input.lesson(), id);
        }
        final String key = cacheKey(id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    redis.delete(key);
                } catch (DataAccessException e) {
                    log.warn("Course cache invalidation failed for {}", key);
                }
            }
        });
        return requireCourse(id);
    }

    String staffLesson(long id) {
        requireCourse(id);
        return db.queryForObject("SELECT lesson FROM course WHERE id=?", String.class, id);
    }

    @Transactional
    Activity createActivity(ActivityInput input) {
        requireCourse(input.courseId());
        LocalDateTime now = db.queryForObject("SELECT NOW(3)", LocalDateTime.class);
        if (!input.endsAt().isAfter(now) || !input.endsAt().isAfter(input.startsAt())
                || input.redeemBy().isBefore(input.endsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请检查领取时间和核销截止时间");
        }
        db.update("""
                INSERT INTO coupon_activity(course_id,title,status,stock_total,stock_left,starts_at,ends_at,redeem_by)
                VALUES(?,?,'OPEN',?,?,?,?,?)
                """, input.courseId(), input.title(), input.stock(), input.stock(), input.startsAt(), input.endsAt(), input.redeemBy());
        Long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return db.queryForObject(ACTIVITIES + " WHERE a.id = ?", this::activity, id);
    }

    void closeActivity(long activityId) {
        if (db.update("UPDATE coupon_activity SET status='CLOSED' WHERE id=?", activityId) == 0
                && Boolean.FALSE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM coupon_activity WHERE id=?)",
                        Boolean.class, activityId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "活动不存在");
        }
    }

    private Course summary(long id) {
        String key = cacheKey(id);
        try {
            Course found = readCache(key);
            if (found != null) return found;
            var lock = locks.getLock(key + ":rebuild");
            if (!lock.tryLock(250, 2000, TimeUnit.MILLISECONDS)) {
                Course rebuilt = readCache(key);
                if (rebuilt != null) return rebuilt;
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "课程正在加载，请稍后重试");
            }
            try {
                Course rebuilt = readCache(key);
                if (rebuilt != null) return rebuilt;
                Course course = requireCourse(id);
                redis.opsForValue().set(key, json.writeValueAsString(course),
                        Duration.ofSeconds(45 + ThreadLocalRandom.current().nextInt(16)));
                return course;
            } finally {
                try {
                    lock.unlock();
                } catch (RedisException | IllegalMonitorStateException e) {
                    log.debug("Course cache rebuild lock expired or became unavailable for {}", id);
                }
            }
        } catch (DataAccessException | JsonProcessingException | RedisException error) {
            return requireCourse(id);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "课程加载被中断");
        }
    }

    private Course readCache(String key) throws JsonProcessingException {
        String value = redis.opsForValue().get(key);
        return value == null ? null : json.readValue(value, Course.class);
    }

    private Course requireCourse(long id) {
        return db.query(SUMMARY + " WHERE id = ?", this::course, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "课程不存在"));
    }

    private Course course(ResultSet rs, int index) throws SQLException {
        return new Course(rs.getLong("id"), rs.getString("title"), rs.getString("category"), rs.getString("summary"));
    }

    private Activity activity(ResultSet rs, int index) throws SQLException {
        return new Activity(rs.getLong("id"), rs.getLong("course_id"), rs.getString("title"),
                rs.getString("course_title"), rs.getString("status"), rs.getInt("stock_total"), rs.getInt("stock_left"),
                rs.getObject("starts_at", LocalDateTime.class), rs.getObject("ends_at", LocalDateTime.class),
                rs.getObject("redeem_by", LocalDateTime.class), rs.getObject("server_time", LocalDateTime.class),
                rs.getLong("pending"), rs.getLong("issued"));
    }

    private String cacheKey(long id) {
        return "studystep:catalog:v2:course:" + id;
    }
}
