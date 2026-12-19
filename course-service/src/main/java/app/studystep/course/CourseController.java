package app.studystep.course;

import static app.studystep.course.CourseModels.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class CourseController {
    record Result<T>(int code, String message, T data) {
        static <T> Result<T> ok(T data) {
            return new Result<>(0, "OK", data);
        }
    }

    private static final String AUTH = "Authorization";
    private final CourseCatalog catalog;
    private final CouponService coupons;
    private final CourseSecurity security;

    CourseController(CourseCatalog catalog, CouponService coupons, CourseSecurity security) {
        this.catalog = catalog;
        this.coupons = coupons;
        this.security = security;
    }

    @GetMapping("/api/courses")
    Result<List<Course>> courses(@RequestHeader(value = AUTH, required = false) String token,
                                  @RequestParam(defaultValue = "false") boolean mine) {
        long user = security.student(token);
        return Result.ok(catalog.courses(mine ? user : null));
    }

    @GetMapping("/api/courses/{courseId}")
    Result<Detail> detail(@PathVariable long courseId, @RequestHeader(value = AUTH, required = false) String token) {
        return Result.ok(catalog.detail(courseId, security.student(token)));
    }

    @PostMapping("/api/coupon-activities/{activityId}/claims")
    ResponseEntity<Result<Claim>> claim(@PathVariable long activityId,
                                         @RequestHeader(value = AUTH, required = false) String token) {
        Claim claim = coupons.claim(activityId, security.student(token));
        return ResponseEntity.status("PENDING".equals(claim.status()) ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(Result.ok(claim));
    }

    @GetMapping("/api/coupon-activities/{activityId}/my-claim")
    Result<Claim> myClaim(@PathVariable long activityId, @RequestHeader(value = AUTH, required = false) String token) {
        return Result.ok(coupons.findClaim(activityId, security.student(token)));
    }

    @GetMapping("/api/my-coupons")
    Result<List<Coupon>> myCoupons(@RequestHeader(value = AUTH, required = false) String token) {
        return Result.ok(coupons.myCoupons(security.student(token)));
    }

    @PostMapping("/api/my-coupons/{couponId}/redeem")
    Result<Entitlement> redeem(@PathVariable long couponId,
                               @RequestHeader(value = AUTH, required = false) String token) {
        return Result.ok(coupons.redeem(couponId, security.student(token)));
    }

    @GetMapping("/internal/courses/{courseId}/entitlements/{userId}")
    Entitlement entitlement(@PathVariable long courseId, @PathVariable long userId,
                            @RequestHeader(value = "X-StudyStep-Internal", required = false) String key) {
        security.requireInternal(key);
        return new Entitlement(courseId, catalog.unlocked(courseId, userId));
    }

    @GetMapping("/api/admin/learning/courses")
    Result<List<Course>> adminCourses(@RequestHeader(value = AUTH, required = false) String token) {
        security.staff(token);
        return Result.ok(catalog.courses(null));
    }

    @GetMapping("/api/admin/learning/courses/{courseId}/lesson")
    Result<String> adminLesson(@PathVariable long courseId, @RequestHeader(value = AUTH, required = false) String token) {
        security.staff(token);
        return Result.ok(catalog.staffLesson(courseId));
    }

    @PostMapping("/api/admin/learning/courses")
    Result<Course> createCourse(@RequestHeader(value = AUTH, required = false) String token,
                                @RequestBody @Valid CourseInput input) {
        security.staff(token);
        return Result.ok(catalog.edit(null, input));
    }

    @PutMapping("/api/admin/learning/courses/{courseId}")
    Result<Course> editCourse(@PathVariable long courseId, @RequestHeader(value = AUTH, required = false) String token,
                               @RequestBody @Valid CourseInput input) {
        security.staff(token);
        return Result.ok(catalog.edit(courseId, input));
    }

    @GetMapping("/api/admin/learning/activities")
    Result<List<Activity>> adminActivities(@RequestHeader(value = AUTH, required = false) String token) {
        security.staff(token);
        return Result.ok(catalog.activities(null));
    }

    @PostMapping("/api/admin/learning/activities")
    Result<Activity> createActivity(@RequestHeader(value = AUTH, required = false) String token,
                                    @RequestBody @Valid ActivityInput input) {
        security.staff(token);
        return Result.ok(catalog.createActivity(input));
    }

    @PutMapping("/api/admin/learning/activities/{activityId}/close")
    Result<Void> closeActivity(@PathVariable long activityId,
                                @RequestHeader(value = AUTH, required = false) String token) {
        security.staff(token);
        catalog.closeActivity(activityId);
        return Result.ok(null);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Result<Void>> status(ResponseStatusException error) {
        var response = ResponseEntity.status(error.getStatusCode());
        if (error.getStatusCode().value() == 429) response.header("Retry-After", "1");
        return response.body(new Result<>(error.getStatusCode().value(), error.getReason(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Result<Void>> validation(MethodArgumentNotValidException error) {
        var field = error.getBindingResult().getFieldError();
        String message = field == null ? "请检查输入" : "请检查字段 " + field.getField();
        return ResponseEntity.badRequest().body(new Result<>(400, message, null));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Result<Void>> storage(DataAccessException error) {
        org.slf4j.LoggerFactory.getLogger(CourseController.class).warn("Course database request failed", error);
        return ResponseEntity.status(503).body(new Result<>(503, "课程服务暂不可用，请稍后重试", null));
    }
}
