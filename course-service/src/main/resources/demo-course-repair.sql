-- Repair only exact values from the two original demo seed rows.
-- MySQL's latin1 includes the Windows-1252 mappings used in the damaged data.
UPDATE course AS c
JOIN (
  SELECT 1 AS id, 'Java 后端基础' AS title, '后端开发' AS category, '从 Java 语言、集合与 HTTP 入手，掌握服务端开发常用概念，并完成随堂测验。' AS summary,
         '第一节 · Java 类型与集合\n基本类型保存数值，引用类型指向对象。List 保持插入顺序并允许重复，Set 表达去重集合，Map 管理键值关联。\n\n第二节 · HTTP 与数据服务\n认证失败通常返回 401，权限不足返回 403。数据库负责持久化，缓存承担重复读取，消息队列将耗时任务从请求链路移出。\n\n学习任务\n用自己的话解释 List 和 Set 的区别，再进入下方课程测验。' AS former_lesson,
         '## Java 基础与集合\n类继承使用 extends，实现接口使用 implements。int、boolean 和 double 是基本类型，String 是引用类型。\nList 保留顺序并允许重复，例如保存考试中的作答顺序。Set 适合做去重，Map 适合按题号查答案。\n\n## HTTP 与后端配置\n401 表示需要有效的身份认证，403 表示服务器拒绝访问。诊断登录、角色权限和资源归属时，先区分这两个状态码。\nSpring Boot 常见的配置文件有 application.yml 和 application.properties。环境变量可以为各部署环境提供独立的配置值。\n\n## 存储、缓存与消息\nMySQL 保存业务数据。复习 InnoDB 的事务隔离级别，思考为什么两个并发事务可能看到不同的快照。\nRedis 可存储热点数据，减少重复回源。RocketMQ 可将发券或阅卷放到请求返回之后处理，消费者要能识别重复消息。\n\n## 自测练习\n为一个答题页选择保存题目顺序、去重已答题号和按题号查答案的数据结构。\n比较“没有登录”和“登录后尝试访问别人的试卷”应返回的状态。\n完成练习后，进入页面下方的课程测验。' AS new_lesson
  UNION ALL
  SELECT 2 AS id, '缓存与数据一致性' AS title, '系统设计' AS category, '学习旁路缓存、热点回源控制以及数据库与缓存的职责边界。' AS summary,
         '先从读取路径入手。缓存命中时直接返回，未命中时从数据库获取。数据库写入成功后删除缓存，后续读取重新填充。\n\n练习\n画出缓存失效时两个实例同时回源的时序，再比较加互斥锁前后的数据库查询数。' AS former_lesson,
         '## 旁路缓存\n读操作先查 Redis，未命中时从数据库读取，再把结果以有限的 TTL 写回缓存。\n写操作先在数据库内提交，再删除对应的缓存键。后续读取重新填充缓存，数据库继续作为业务事实来源。\n\n## 热点回源\n同一个热门课程的缓存失效时，多台实例可能同时回源。用按课程 ID 划分的 Redisson 锁串行重建缓存。\n拿到锁后再查一次缓存，发现其他实例已经写回即可直接读取。只让需要重建的请求访问数据库。\n\n## 缓存与券库存\n课程摘要允许在短时间内展示旧值。券库存与用户权益依赖数据库中的事务、条件扣减和唯一约束；缓存只能改善读性能。\n学习资料按当前用户的课程权益读取，不能用公共课程摘要缓存替代权限校验。\n\n## 自测练习\n画出两台实例同时发现缓存未命中时的读请求时序，并用日志数一数加锁前后的回源次数。\n模拟一次缓存删除失败，判断旧摘要能出现多久，以及学生的课程权限应由哪个数据源决定。' AS new_lesson
) AS seed ON seed.id = c.id
SET c.title = CASE
      WHEN BINARY c.title = BINARY CONVERT(CONVERT(BINARY seed.title USING latin1) USING utf8mb4)
      THEN seed.title ELSE c.title END,
    c.category = CASE
      WHEN BINARY c.category = BINARY CONVERT(CONVERT(BINARY seed.category USING latin1) USING utf8mb4)
      THEN seed.category ELSE c.category END,
    c.summary = CASE
      WHEN BINARY c.summary = BINARY CONVERT(CONVERT(BINARY seed.summary USING latin1) USING utf8mb4)
      THEN seed.summary ELSE c.summary END,
    c.lesson = CASE
      WHEN BINARY c.lesson IN (BINARY seed.former_lesson,
             BINARY CONVERT(CONVERT(BINARY seed.former_lesson USING latin1) USING utf8mb4))
      THEN seed.new_lesson ELSE c.lesson END;

UPDATE coupon_activity AS a
JOIN (
  SELECT 1 AS id, 1 AS course_id, 'Java 后端基础 · 开学体验' AS title
  UNION ALL
  SELECT 2 AS id, 2 AS course_id, '缓存与数据一致性 · 限量体验' AS title
) AS seed ON seed.id = a.id AND seed.course_id = a.course_id
SET a.title = seed.title
WHERE BINARY a.title = BINARY CONVERT(CONVERT(BINARY seed.title USING latin1) USING utf8mb4);
