package com.examforge.exam;

import com.examforge.common.BusinessException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CourseAccess {
    private final RestClient courses;
    private final String internalKey;

    public CourseAccess(@Value("${studystep.course-url}") String url,
                        @Value("${studystep.internal-key}") String internalKey) {
        var transport = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(600)).build();
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofMillis(1200));
        this.courses = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.internalKey = internalKey;
    }

    public void require(long courseId, long userId) {
        Entitlement entitlement;
        try {
            entitlement = courses.get().uri("/internal/courses/{course}/entitlements/{user}", courseId, userId)
                    .header("X-StudyStep-Internal", internalKey).retrieve().body(Entitlement.class);
        } catch (RestClientException failure) {
            throw new BusinessException(503, "暂时无法核验课程权益，请稍后重试");
        }
        if (entitlement == null || entitlement.courseId() != courseId || !entitlement.unlocked()) {
            throw new BusinessException(403, "请先核销课券解锁课程");
        }
    }

    private record Entitlement(long courseId, boolean unlocked) {}
}
