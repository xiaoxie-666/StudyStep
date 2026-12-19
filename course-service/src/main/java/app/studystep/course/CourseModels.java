package app.studystep.course;

import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;

final class CourseModels {
    private CourseModels() {}

    record Course(long id, String title, String category, String summary) {}
    record Detail(Course course, boolean unlocked, String lesson, List<Activity> activities) {}
    record Activity(long id, long courseId, String title, String courseTitle, String status,
                    int stockTotal, int stockLeft, LocalDateTime startsAt, LocalDateTime endsAt,
                    LocalDateTime redeemBy, LocalDateTime serverTime, long pending, long issued) {}
    record Claim(long id, long activityId, String status, LocalDateTime createdAt, LocalDateTime issuedAt) {}
    record Coupon(long id, long courseId, String courseTitle, String status, LocalDateTime expiresAt) {}
    record Entitlement(long courseId, boolean unlocked) {}
    record CourseInput(@NotBlank @Size(max = 100) String title, @NotBlank @Size(max = 40) String category,
                       @NotBlank @Size(max = 500) String summary, @NotBlank @Size(max = 10000) String lesson) {}
    record ActivityInput(@Positive long courseId, @NotBlank @Size(max = 100) String title,
                         @Min(1) @Max(1000000) int stock, @NotNull LocalDateTime startsAt,
                         @NotNull LocalDateTime endsAt, @NotNull LocalDateTime redeemBy) {}
}
