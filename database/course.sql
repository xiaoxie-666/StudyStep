SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS studystep_course CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'studystep_course'@'%' IDENTIFIED BY 'course-local-only';
GRANT SELECT, INSERT, UPDATE, DELETE ON studystep_course.* TO 'studystep_course'@'%';
USE studystep_course;

CREATE TABLE course (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  title VARCHAR(100) NOT NULL, category VARCHAR(40) NOT NULL,
  summary VARCHAR(500) NOT NULL, lesson TEXT NOT NULL
);
CREATE TABLE coupon_activity (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  course_id BIGINT NOT NULL,
  title VARCHAR(100) NOT NULL,
  status VARCHAR(12) NOT NULL,
  stock_total INT NOT NULL,
  stock_left INT NOT NULL,
  starts_at DATETIME(3) NOT NULL, ends_at DATETIME(3) NOT NULL, redeem_by DATETIME(3) NOT NULL,
  CONSTRAINT check_stock CHECK (stock_left >= 0 AND stock_left <= stock_total),
  FOREIGN KEY (course_id) REFERENCES course(id),
  INDEX activity_course (course_id, id)
);
CREATE TABLE coupon_claim (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  activity_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
  status VARCHAR(12) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), issued_at DATETIME(3),
  UNIQUE KEY claim_once (activity_id, user_id),
  INDEX claim_pending (status, created_at, id),
  FOREIGN KEY (activity_id) REFERENCES coupon_activity(id)
);
CREATE TABLE user_coupon (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  claim_id BIGINT NOT NULL UNIQUE, course_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
  expires_at DATETIME(3) NOT NULL, redeemed_at DATETIME(3),
  FOREIGN KEY (claim_id) REFERENCES coupon_claim(id),
  FOREIGN KEY (course_id) REFERENCES course(id),
  INDEX coupon_owner (user_id, id)
);
CREATE TABLE course_entitlement (
  user_id BIGINT NOT NULL, course_id BIGINT NOT NULL, coupon_id BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, course_id),
  FOREIGN KEY (course_id) REFERENCES course(id),
  FOREIGN KEY (coupon_id) REFERENCES user_coupon(id)
);
CREATE TABLE coupon_outbox (
  claim_id BIGINT PRIMARY KEY,
  state VARCHAR(12) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
  next_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  lease_token CHAR(36), lease_until DATETIME(3), sent_at DATETIME(3), message_id VARCHAR(128),
  last_error VARCHAR(200),
  FOREIGN KEY (claim_id) REFERENCES coupon_claim(id),
  INDEX outbox_dispatch (state, next_at, claim_id)
);

INSERT INTO course(id,title,category,summary,lesson) VALUES
(1,'Java 后端基础','后端开发','从 Java 语言、集合与 HTTP 入手，掌握服务端开发常用概念，并完成随堂测验。',
'第一节 · Java 类型与集合\n基本类型保存数值，引用类型指向对象。List 保持插入顺序并允许重复，Set 表达去重集合，Map 管理键值关联。\n\n第二节 · HTTP 与数据服务\n认证失败通常返回 401，权限不足返回 403。数据库负责持久化，缓存承担重复读取，消息队列将耗时任务从请求链路移出。\n\n学习任务\n用自己的话解释 List 和 Set 的区别，再进入下方课程测验。'),
(2,'缓存与数据一致性','系统设计','学习旁路缓存、热点回源控制以及数据库与缓存的职责边界。',
'先从读取路径入手。缓存命中时直接返回，未命中时从数据库获取。数据库写入成功后删除缓存，后续读取重新填充。\n\n练习\n画出缓存失效时两个实例同时回源的时序，再比较加互斥锁前后的数据库查询数。');
INSERT INTO coupon_activity(course_id,title,status,stock_total,stock_left,starts_at,ends_at,redeem_by) VALUES
(1,'Java 后端基础 · 开学体验','OPEN',100,100,NOW() - INTERVAL 1 DAY,NOW() + INTERVAL 14 DAY,NOW() + INTERVAL 30 DAY),
(2,'缓存与数据一致性 · 限量体验','OPEN',60,60,NOW() - INTERVAL 1 DAY,NOW() + INTERVAL 14 DAY,NOW() + INTERVAL 30 DAY);
