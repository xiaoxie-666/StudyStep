package com.examforge.attempt;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.examforge.attempt.entity.AnswerRecordEntity;
import com.examforge.attempt.entity.ExamAttemptEntity;
import com.examforge.attempt.mapper.AnswerRecordMapper;
import com.examforge.attempt.mapper.ExamAttemptMapper;
import com.examforge.common.ApiDtos.*;
import com.examforge.common.BusinessException;
import com.examforge.exam.entity.ExamEntity;
import com.examforge.exam.mapper.ExamMapper;
import com.examforge.exam.mapper.ExamAdmissionRow;
import com.examforge.exam.mapper.ExamQuestionDetailRow;
import com.examforge.exam.mapper.ExamQuestionMapper;
import com.examforge.grading.entity.GradeResultEntity;
import com.examforge.grading.mapper.GradeResultMapper;
import com.examforge.mq.entity.OutboxEventEntity;
import com.examforge.mq.mapper.OutboxEventMapper;
import com.examforge.user.entity.UserEntity;
import com.examforge.user.mapper.UserMapper;
import com.examforge.exam.CourseAccess;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ExamAttemptService {

    private final ExamAttemptMapper attempts;
    private final AnswerRecordMapper answers;
    private final ExamMapper exams;
    private final ExamQuestionMapper links;
    private final OutboxEventMapper outbox;
    private final GradeResultMapper grades;
    private final UserMapper users;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final CourseAccess courseAccess;

    public ExamAttemptService(
            ExamAttemptMapper attempts,
            AnswerRecordMapper answers,
            ExamMapper exams,
            ExamQuestionMapper links,
            OutboxEventMapper outbox,
            GradeResultMapper grades,
            UserMapper users,
            ObjectMapper json,
            TransactionTemplate transactions,
            CourseAccess courseAccess) {
        this.attempts = attempts;
        this.answers = answers;
        this.exams = exams;
        this.links = links;
        this.outbox = outbox;
        this.grades = grades;
        this.users = users;
        this.json = json;
        this.transactions = transactions;
        this.courseAccess = courseAccess;
    }

    public AttemptView start(Long examId, Long userId) {
        ExamAttemptEntity existing = attempts.selectByExamAndUser(examId, userId);
        if (existing != null) return detail(existing);

        ExamEntity current = exams.selectById(examId);
        if (current == null) throw new BusinessException(404, "考试不存在");
        Long courseId = current.getCourseId();
        if (courseId != null) courseAccess.require(courseId, userId);

        try {
            return transactions.execute(status -> createAttempt(examId, userId, courseId));
        } catch (DuplicateKeyException duplicate) {
            // Read through a fresh transaction after the losing insert rolled back.
            ExamAttemptEntity winner = attempts.selectByExamAndUser(examId, userId);
            if (winner != null) return detail(winner);
            throw duplicate;
        }
    }

    private AttemptView createAttempt(Long examId, Long userId, Long verifiedCourseId) {
        ExamAdmissionRow exam = exams.selectAdmissionForShare(examId, userId);
        if (exam == null) throw new BusinessException(404, "考试不存在");
        if (exam.getCandidateStatus() == null || exam.getCandidateStatus() != 1) {
            throw new BusinessException(403, "考生账号不可用，无法参加考试");
        }
        if (!Objects.equals(verifiedCourseId, exam.getCourseId())) {
            throw new BusinessException(409, "课程关联已变更，请重试");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!"PUBLISHED".equals(exam.getStatus()) || now.isBefore(exam.getStartTime())
                || !now.isBefore(exam.getEndTime())) {
            throw new BusinessException(409, "考试当前未开放");
        }

        try {
            // Fetch paper links and question-bank rows with one JOIN. The former
            // implementation issued one additional SELECT for every question.
            List<SnapshotQuestion> snapshot = new ArrayList<>();
            for (ExamQuestionDetailRow question : links.selectQuestionDetailsByExamId(examId)) {
                List<String> options = json.readValue(
                        question.getOptionsJson() == null ? "[]" : question.getOptionsJson(),
                        new TypeReference<List<String>>() {
                        }
                );
                snapshot.add(new SnapshotQuestion(
                        question.getQuestionId(),
                        question.getType(),
                        question.getContent(),
                        options,
                        question.getCorrectAnswer(),
                        question.getScore(),
                        question.getAnalysis()
                ));
            }

            if (snapshot.isEmpty()) {
                throw new BusinessException("试卷没有可用题目");
            }

            LocalDateTime deadline = now.plusMinutes(exam.getDurationMinutes());
            if (deadline.isAfter(exam.getEndTime())) {
                deadline = exam.getEndTime();
            }

            ExamAttemptEntity attempt = new ExamAttemptEntity();
            attempt.setExamId(examId);
            attempt.setUserId(userId);
            attempt.setStatus("IN_PROGRESS");
            attempt.setStartedAt(now);
            attempt.setDeadlineAt(deadline);
            attempt.setQuestionSnapshot(json.writeValueAsString(snapshot));
            attempt.setVersion(0);
            attempt.setCreateTime(now);
            attempt.setUpdateTime(now);
            attempts.insert(attempt);

            OutboxEventEntity timeoutEvent = new OutboxEventEntity();
            timeoutEvent.setEventKey("TIMEOUT:" + attempt.getId());
            timeoutEvent.setEventType("TIMEOUT");
            timeoutEvent.setPayload(json.writeValueAsString(Map.of(
                    "type", "TIMEOUT",
                    "attemptId", attempt.getId(),
                    "eventKey", "TIMEOUT:" + attempt.getId()
            )));
            timeoutEvent.setStatus("PENDING");
            timeoutEvent.setRetryCount(0);
            timeoutEvent.setDeliverAt(deadline);
            timeoutEvent.setNextRetryAt(now);
            timeoutEvent.setCreateTime(now);
            timeoutEvent.setUpdateTime(now);
            outbox.insert(timeoutEvent);

            // We already have the exam title and snapshot; avoid re-reading the
            // exam and the (still empty) answer table just to build the response.
            return detail(attempt, exam.getTitle(), snapshot, Map.of());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("无法生成考试快照", e);
        }
    }

    @Transactional
    public AttemptView get(Long attemptId, Long userId) {
        ExamAttemptEntity attempt = attempts.selectByIdForUpdate(attemptId);
        if (attempt == null) {
            throw new BusinessException("考试记录不存在");
        }
        if (!Objects.equals(attempt.getUserId(), userId)) {
            throw new BusinessException(403, "无权查看该考试记录");
        }
        if ("IN_PROGRESS".equals(attempt.getStatus())
                && !LocalDateTime.now().isBefore(attempt.getDeadlineAt())) {
            submitInternal(attempt);
            attempt = attempts.selectById(attemptId);
        }
        return detail(attempt);
    }

    public AttemptView getForGrading(Long attemptId) {
        return detail(require(attemptId));
    }

    @Transactional
    public SaveAnswerOutcome saveAnswer(Long attemptId, Long userId, SaveAnswerRequest request) {
        ExamAttemptEntity attempt = attempts.selectByIdForUpdate(attemptId);
        if (attempt == null) {
            throw new BusinessException("考试记录不存在");
        }
        if (!Objects.equals(attempt.getUserId(), userId)) {
            throw new BusinessException(403, "无权修改该答题记录");
        }
        if (!"IN_PROGRESS".equals(attempt.getStatus())) {
            throw new BusinessException("考试已交卷，不能继续答题");
        }
        if (!LocalDateTime.now().isBefore(attempt.getDeadlineAt())) {
            submitInternal(attempt);
            return new SaveAnswerOutcome(null, true);
        }

        snapshot(attempt).stream()
                .filter(question -> Objects.equals(question.questionId(), request.questionId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException("题目不属于当前试卷"));

        if (request.version() == null || request.version() < 0) {
            throw new BusinessException(400, "答案版本号无效，请刷新试卷后重试");
        }

        String answer = request.answer() == null ? "" : request.answer().trim();
        // Ensure compatibility with older attempts that may not yet have an
        // answer row for this question. INSERT IGNORE is a no-op for existing rows.
        answers.insertIfAbsent(attemptId, request.questionId());

        // The attempt row is already locked above, which serializes answer saves
        // against submission. The version predicate is the final optimistic-lock
        // fence; no answer-row SELECT FOR UPDATE or read-after-write is needed.
        if (answers.updateAnswerByVersion(
                attemptId, request.questionId(), answer, request.version()) != 1) {
            throw new BusinessException(409, "答案已被更新，请刷新后重新保存");
        }

        int newVersion = request.version() + 1;
        return new SaveAnswerOutcome(
                new SaveAnswerResponse(
                        request.questionId(),
                        answer,
                        newVersion,
                        LocalDateTime.now()
                ),
                false
        );
    }

    @Transactional
    public void submit(Long attemptId, Long userId) {
        ExamAttemptEntity attempt = attempts.selectByIdForUpdate(attemptId);
        if (attempt == null) {
            throw new BusinessException("考试记录不存在");
        }
        if (!Objects.equals(attempt.getUserId(), userId)) {
            throw new BusinessException(403, "无权提交该考试");
        }
        submitInternal(attempt);
    }

    @Transactional
    public boolean autoSubmit(Long attemptId) {
        ExamAttemptEntity attempt = attempts.selectByIdForUpdate(attemptId);
        if (attempt == null || !"IN_PROGRESS".equals(attempt.getStatus())) {
            return true;
        }
        if (LocalDateTime.now().isBefore(attempt.getDeadlineAt())) {
            return false;
        }
        submitInternal(attempt);
        return true;
    }

    private void submitInternal(ExamAttemptEntity attempt) {
        if (attempts.markSubmitted(attempt.getId()) == 0) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        OutboxEventEntity event = new OutboxEventEntity();
        event.setEventKey("GRADE:" + attempt.getId());
        event.setEventType("GRADE");
        try {
            event.setPayload(json.writeValueAsString(Map.of(
                    "type", "GRADE",
                    "attemptId", attempt.getId(),
                    "eventKey", "GRADE:" + attempt.getId()
            )));
        } catch (Exception e) {
            throw new BusinessException("生成阅卷事件失败");
        }
        event.setStatus("PENDING");
        event.setRetryCount(0);
        event.setNextRetryAt(now);
        event.setCreateTime(now);
        event.setUpdateTime(now);
        outbox.insert(event);

    }

    public List<ResultView> myResults(Long userId) {
        return grades.selectByUser(userId).stream().map(this::resultView).toList();
    }

    public ResultView result(Long attemptId, Long userId) {
        GradeResultEntity grade = grades.selectByAttemptId(attemptId);
        if (grade == null) {
            throw new BusinessException("成绩尚未生成");
        }
        if (!Objects.equals(grade.getUserId(), userId)) {
            throw new BusinessException(403, "无权查看该成绩");
        }
        return resultView(grade);
    }

    public List<GradeResultEntity> pendingGrades() {
        return grades.selectPendingManual();
    }

    public GradingDetail gradingDetail(Long attemptId) {
        ExamAttemptEntity attempt = require(attemptId);
        UserEntity user = users.selectById(attempt.getUserId());
        GradeResultEntity grade = grades.selectByAttemptId(attemptId);
        return new GradingDetail(
                detail(attempt),
                user == null ? "未知考生" : user.getDisplayName(),
                grade == null ? BigDecimal.ZERO : grade.getObjectiveScore(),
                grade == null ? BigDecimal.ZERO : grade.getSubjectiveScore(),
                grade == null ? "WAITING" : grade.getStatus()
        );
    }

    private ResultView resultView(GradeResultEntity grade) {
        ExamEntity exam = exams.selectById(grade.getExamId());
        UserEntity user = users.selectById(grade.getUserId());
        return new ResultView(
                grade.getAttemptId(),
                grade.getExamId(),
                exam == null ? "" : exam.getTitle(),
                user == null ? "" : user.getDisplayName(),
                grade.getObjectiveScore(),
                grade.getSubjectiveScore(),
                grade.getTotalScore(),
                grade.getStatus(),
                grade.getGradedAt()
        );
    }

    public ExamAttemptEntity require(Long id) {
        ExamAttemptEntity attempt = attempts.selectById(id);
        if (attempt == null) {
            throw new BusinessException("考试记录不存在");
        }
        return attempt;
    }

    public List<SnapshotQuestion> snapshot(ExamAttemptEntity attempt) {
        try {
            return json.readValue(
                    attempt.getQuestionSnapshot(),
                    new TypeReference<List<SnapshotQuestion>>() {
                    }
            );
        } catch (Exception e) {
            throw new BusinessException("试卷快照解析失败");
        }
    }

    /**
     * DB answer/version is authoritative. A cached answer is used only when
     * its version exactly matches the persisted row version.
     */
    private AttemptView detail(ExamAttemptEntity attempt) {
        ExamEntity exam = exams.selectById(attempt.getExamId());
        Map<Long, AnswerRecordEntity> answerMap = new HashMap<>();
        for (AnswerRecordEntity answer : answers.selectByAttempt(attempt.getId())) {
            answerMap.put(answer.getQuestionId(), answer);
        }

        return detail(attempt, exam == null ? "" : exam.getTitle(), snapshot(attempt), answerMap);
    }

    private AttemptView detail(
            ExamAttemptEntity attempt,
            String examTitle,
            List<SnapshotQuestion> questions,
            Map<Long, AnswerRecordEntity> answerMap) {
        List<AttemptQuestionView> questionViews = new ArrayList<>();
        for (SnapshotQuestion question : questions) {
            AnswerRecordEntity persisted = answerMap.get(question.questionId());
            String answerText = persisted == null || persisted.getAnswer() == null
                    ? ""
                    : persisted.getAnswer();

            questionViews.add(new AttemptQuestionView(
                    question.questionId(),
                    question.type(),
                    question.content(),
                    question.options(),
                    question.score(),
                    answerText,
                    persisted == null ? 0 : persisted.getVersion()
            ));
        }

        return new AttemptView(
                attempt.getId(),
                attempt.getExamId(),
                examTitle,
                attempt.getStatus(),
                attempt.getStartedAt(),
                attempt.getDeadlineAt(),
                attempt.getSubmittedAt(),
                questionViews,
                LocalDateTime.now()
        );
    }

    public record SaveAnswerOutcome(SaveAnswerResponse response, boolean submittedDueToTimeout) {
    }


    public record SnapshotQuestion(
            Long questionId,
            String type,
            String content,
            List<String> options,
            String correctAnswer,
            BigDecimal score,
            String analysis
    ) {
    }
}
