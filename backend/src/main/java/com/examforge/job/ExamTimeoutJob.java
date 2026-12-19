package com.examforge.job;

import com.examforge.attempt.ExamAttemptService;
import com.examforge.attempt.mapper.ExamAttemptMapper;
import com.examforge.grading.GradingService;
import com.xxl.job.core.handler.annotation.XxlJob;
import java.time.LocalDateTime;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
public class ExamTimeoutJob {
    private final ExamAttemptMapper mapper;
    private final ExamAttemptService attempts;
    private final GradingService grading;

    public ExamTimeoutJob(ExamAttemptMapper mapper, ExamAttemptService attempts, GradingService grading) {
        this.mapper = mapper;
        this.attempts = attempts;
        this.grading = grading;
    }

    @Scheduled(fixedDelayString = "${studystep.timeout-scan-ms:15000}")
    @XxlJob("scanTimeoutAttempts")
    public void scanTimeoutAttempts() {
        for (var attempt : mapper.selectExpired(LocalDateTime.now())) {
            try {
                attempts.autoSubmit(attempt.getId());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(getClass()).warn("Timeout recovery failed, attemptId={}", attempt.getId(), e);
            }
        }
    }

    @Scheduled(fixedDelayString = "${studystep.grade-scan-ms:15000}")
    @XxlJob("reconcileSubmittedAttempts")
    public void reconcileSubmittedAttempts() {
        for (var attempt : mapper.selectSubmittedWithoutGrade()) {
            try {
                grading.grade(attempt.getId());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(getClass()).warn("Grade recovery failed, attemptId={}", attempt.getId(), e);
            }
        }
    }
}
