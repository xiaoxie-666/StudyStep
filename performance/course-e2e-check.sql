WITH answer_counts AS (
    SELECT ar.attempt_id, COUNT(*) AS total,
           SUM(ar.version = 1 AND ar.answer IS NOT NULL AND ar.answer <> '') AS written
    FROM examforge.answer_record ar
    JOIN examforge.exam_attempt a ON a.id = ar.attempt_id AND a.exam_id = @EXAM@
    GROUP BY ar.attempt_id
), cohort AS (
    SELECT u.id AS user_id, claim.id AS claim_id, claim.status AS claim_status,
           coupon.id AS coupon_id, coupon.redeemed_at, entitlement.coupon_id AS entitlement_coupon,
           coupon_outbox.state AS coupon_state, a.id AS attempt_id, a.status AS attempt_status,
           COALESCE(ac.total, 0) AS answers, COALESCE(ac.written, 0) AS written,
           grade.status AS grade_status, grade_outbox.status AS grade_event_status
    FROM examforge.sys_user u
    LEFT JOIN studystep_course.coupon_claim claim ON claim.user_id=u.id AND claim.activity_id=@ACTIVITY@
    LEFT JOIN studystep_course.user_coupon coupon ON coupon.claim_id=claim.id AND coupon.user_id=u.id AND coupon.course_id=@COURSE@
    LEFT JOIN studystep_course.course_entitlement entitlement ON entitlement.user_id=u.id AND entitlement.course_id=@COURSE@
    LEFT JOIN studystep_course.coupon_outbox coupon_outbox ON coupon_outbox.claim_id=claim.id
    LEFT JOIN examforge.exam_attempt a ON a.user_id=u.id AND a.exam_id=@EXAM@
    LEFT JOIN answer_counts ac ON ac.attempt_id=a.id
    LEFT JOIN examforge.grade_result grade ON grade.attempt_id=a.id AND grade.user_id=u.id AND grade.exam_id=@EXAM@
    LEFT JOIN examforge.outbox_event grade_outbox ON grade_outbox.event_key=CONCAT('GRADE:',a.id)
    WHERE u.username REGEXP '^loadtest[0-9]+$'
      AND CAST(SUBSTRING(u.username,9) AS UNSIGNED) BETWEEN @START@ AND @END@
)
SELECT COUNT(*) AS cohort,
       (SELECT stock_total FROM studystep_course.coupon_activity WHERE id=@ACTIVITY@) AS stock_total,
       (SELECT stock_left FROM studystep_course.coupon_activity WHERE id=@ACTIVITY@) AS stock_left,
       (SELECT COUNT(*) FROM studystep_course.coupon_claim WHERE activity_id=@ACTIVITY@) AS claim_total,
       COALESCE(SUM(claim_status='ISSUED'),0) AS issued, COUNT(coupon_id) AS coupons,
       COUNT(redeemed_at) AS redeemed, COALESCE(SUM(entitlement_coupon=coupon_id),0) AS entitled,
       COALESCE(SUM(coupon_state='SENT'),0) AS coupon_outbox_sent, COUNT(attempt_id) AS attempts,
       COALESCE(SUM(attempt_status='SUBMITTED'),0) AS submitted, COALESCE(SUM(written),0) AS answers,
       COALESCE(SUM(written=@QUESTIONS@ AND answers=@QUESTIONS@),0) AS complete_papers,
       COALESCE(SUM(grade_status='COMPLETED'),0) AS graded,
       COALESCE(SUM(grade_event_status='SENT'),0) AS grade_outbox_sent
FROM cohort;
