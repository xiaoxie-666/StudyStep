-- Apply once when importing an original ExamForge exam schema into StudyStep.
USE examforge;
ALTER TABLE exam ADD COLUMN course_id BIGINT NULL AFTER id,
  ADD INDEX idx_exam_course_window (course_id,status,start_time,end_time);
