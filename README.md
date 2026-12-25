# StudyStep｜高并发在线课程与测评平台

研阶（StudyStep）面向高校教学与企业培训，覆盖限量课券领取、核销解锁讲义、课程测验、在线答题及成绩查询。项目拆分课程券与考试服务，通过 RocketMQ 异步发券与阅卷，并提供 JMeter 场景和数据库对账脚本。

![StudyStep 管理员发劵页面](docs/screenshots/管理员发劵(额外限制).png)
全部示例图可在 [docs/screenshots](./docs/screenshots/) 中查看。

本地演示环境中，学员核销课券后可阅读或下载讲义，并进入课程测验。

## 技术栈

- **后端与微服务**　Java 17、Spring Boot 3.5、Spring Cloud Gateway、Spring Cloud Alibaba（Nacos）、Spring Security、JWT、MyBatis-Plus
- **数据与并发**　MySQL 8、Redis 7、Lua、Redisson
- **消息与任务**　RocketMQ 5.3、事务 Outbox、XXL-Job 3
- **前端**　Vue 3、TypeScript、Vite、Pinia、Element Plus、ECharts
- **测试与部署**　JMeter 5.6、Maven、Docker Compose

## 主要功能

### 学员端

- 浏览课程、领取限量课券、查询异步发券状态及核销记录
- 按课程权益读取或下载讲义，参加关联测验或通用考试
- 在线答题、自动保存、倒计时交卷及成绩查询

### 教学工作台

- 管理课程和讲义，发布或结束课券活动，查看库存及发券进度。管理员可为活动设置每秒放行上限和优先券开放时间
- 管理账号与角色、维护题库及 Excel 导入导出、组卷并发布考试
- 批阅主观题，查看考试数据和成绩统计

### 并发处理与消息可靠性

- Redis Lua 原子检查用户短时去重和活动放行额度。MySQL 按近期到账记录分配优先券，通过条件扣减和唯一约束保障限量领券
- 领取申请与发券 Outbox 同事务提交，RocketMQ 异步发券，通过状态校验实现幂等消费
- 课程摘要使用旁路缓存，通过 Redisson 分布式锁和双检控制热点回源
- 行锁与答案版本校验协调保存和交卷，延迟消息及补偿任务处理超时交卷和未完成阅卷

## 本地启动

安装并启动 Docker Desktop，在本目录运行。首次启动需要下载镜像与 Maven/npm 依赖。

```powershell
docker compose up -d --build
docker compose ps
```

| 地址 | 用途 |
| --- | --- |
| [http://localhost:8085](http://localhost:8085) | 学员与管理页面 |
| [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health) | 网关健康检查 |
| [http://localhost:8088/xxl-job-admin](http://localhost:8088/xxl-job-admin) | 本地 XXL-Job 管理台 |

端口可在 `.env` 中用 `WEB_PORT`、`GATEWAY_PORT`、`XXL_ADMIN_PORT` 调整。模板为 `.env.example`。应用监听在本机回环地址，数据库、Redis、Nacos 和 RocketMQ 在 Compose 网络内。示例密码和服务密钥用于本地演示。首轮 MySQL 初始化会创建两个业务库、演示课程、课程活动和 XXL-Job 表。旧 ExamForge 的数据卷独立于 StudyStep 命名空间。

| 身份 | 用户名 | 密码 |
| --- | --- | --- |
| 学员 | student | Student@123 |
| 教师 | teacher | Teacher@123 |
| 管理员 | admin | Admin@123 |

## 体验一次完整业务

1. 用学员登录，从「课程广场」打开「Java 后端基础」，领取一张体验券。
2. 发券到账后，在课程详情点「核销并解锁」。也可在「我的课券」选择「核销并学习」。发券期间页面会自动查询领取状态。
3. 在「课程资料」阅读或下载 UTF-8 讲义，随后进入对应课程测验并交卷。到「我的成绩」查看阅卷结果。领取前和到账未核销时，学员只能看到课程简介，资料正文与课程测验均由服务端校验权益。
4. 用教师账号登录「课程运营」，编辑课程或发布新的限量活动。可以从「考试管理」关联课程，添加题目并发布测验。（管理员账号可额外进行活动每秒放行次数和优先劵数量及时间设置）
5. 「在线考试」保留了通用考试入口，演示通用考试含主观题，教师从「人工阅卷」处理。

```powershell
python scripts/smoke_studystep.py
python scripts/smoke_studystep.py --course 2
```

冒烟脚本创建独立的两个学员和一个库存为 1 的活动，检查中文数据、讲义与测验的解锁权限、并发重复领取、售罄、越权、核销幂等、并发开考幂等、提交答案和最终成绩。脚本会保留测试记录，方便查看自增 ID 和日志。若网关端口改动，传入 `--base http://127.0.0.1:<端口>/api`。

课程服务启动时会修复旧版初始化产生的两门演示课程和活动的已知乱码字段。修复按原始字段值匹配，使用现有数据卷即可应用。

## 实际执行 JMeter

### 1. 准备专用账号

从项目目录执行。首次生成很多 BCrypt 密码时，等待 API 完成账号初始化。脚本会检查账号范围的首尾账号。

```powershell
$env:LOADTEST_USERS_ENABLED = 'true'
$env:LOADTEST_USER_COUNT = '1000'
docker compose up -d --no-build api
docker compose logs --tail 50 api
```

### 2. 测集中抢券并对账

```powershell
.\performance\run-coupon.ps1 -JMeter 'D:\Tools\apache-jmeter-5.6.3\bin\jmeter.bat' -Threads 20 -Stock 5
.\performance\run-coupon.ps1 -JMeter 'D:\Tools\apache-jmeter-5.6.3\bin\jmeter.bat' -Threads 1000 -Stock 100
```

每次创建新活动，一条线程使用一个账号，登录后在屏障处集结，再经网关发送抢券请求。报告区分受理、售罄或关闭、429 限流和异常。脚本按活动 ID 查询最终库存、领取人、用户券和 Outbox 投递情况，验收文件在 `performance/results/`。JMeter 的 HTTP 响应时间统计与发券最终对账分属两组指标。结果只反映本次执行环境，记录机器资源、线程数、实例数、限流阈值和数据卷状态。小规模先确认脚本与对账，再增加并发。

### 3. 测考试全流程

先在「考试管理」新建一场**通用考试**，仅添加客观题，设置当前时间可进入并发布。记下列表的考试 ID；每轮使用新考试。用独立活动压测领券，现有 JMeter 的考试压测计划继续覆盖登录、查列表、开考、逐题保存、交卷、异步阅卷和数据库验收。

```powershell
.\ExamForge_JMeter_Performance\run-loadtest.ps1 -Plan full -ExamId 3 -Threads 20 -Ramp 5 -StartGroupSize 0 -SubmitGroupSize 0 -JMeterPath 'D:\Tools\apache-jmeter-5.6.3\bin\jmeter.bat'
```

将示例 `-ExamId 3` 替换为本轮考试 ID。放大流量后同时查看 JTL、`verification.txt` 和 MQ/Worker 日志。原目录另提供 `entry`、`steady` 场景。该目录沿用旧名称以兼容脚本。自带的 `prepare-test-environment.ps1` 是带备份的旧考试重置脚本，常规复测使用新考试即可。

### 4. 测课程券到成绩全链路

```powershell
python performance/run-course-flow.py --jmeter-home D:/Tools/apache-jmeter-5.6.3 --threads 1000 --ramp 90
```

每次创建专用课程、课券活动和四道客观题试卷。学员经网关登录，验证未核销时讲义正文不可见，再领券、等待到账、核销、读取讲义、开考、保存答案、交卷并查询最终成绩。脚本按同一批学员关联两个数据库，检查库存、领取记录、用户券、课程权益、答题及成绩，也检查发券和阅卷 Outbox 状态。JTL、HTML 报告、验收 JSON 及填入本轮 ID 的对账 SQL 位于 `performance/results/`。

扩大到 2,000 人时先将 `LOADTEST_USER_COUNT` 配为 `2000`，用相同的 Compose 启动方式补齐 `loadtest1001` 至 `loadtest3000`，再运行以下命令。

```powershell
python performance/run-course-flow.py --jmeter-home D:/Tools/apache-jmeter-5.6.3 --threads 2000 --ramp 120 --questions 8
```

列表稳态计划可通过 `-ThinkTimeMs` 分档调节施压强度。对每轮结果目录运行 `python performance/summarize-steady.py <结果目录>`，得到考试列表在稳态区间内的 QPS、P95、P99 和每 10 秒吞吐数据。

## 项目结构

| 路径 | 内容 |
| --- | --- |
| `backend/` | 既有考试域与账号，独立 API/Worker 进程，共享考试 schema。MySQL 保证准入与答题并发，RocketMQ 与扫描任务处理考试超时和阅卷。 |
| `course-service/` | 课程、课券活动、库存、发券 Outbox 和课程权益。Redis Lua 频控，课程摘要使用旁路缓存，Redisson 协调回填。 |
| `gateway/` | Spring Cloud Gateway 统一入口，通过 Nacos 发现两个业务服务。领券限流按网关实例执行。 |
| `frontend/` | Vue 3、TypeScript、Element Plus，学员端和教学工作台。 |
| `database/` | 全新环境初始化、Broker 配置，及导入旧考试库时一次性添加课程字段的迁移 SQL。 |
| `performance/` | 课程券 JMX、命令行启动与数据库验收。 |

抢券成功受理时，库存扣减、领取申请和 Outbox 在一个数据库事务内提交。消息可重投，消费者以领取申请行锁和用户券唯一键保证幂等。核销和课程权限写入也在一个本地事务中完成。课程内容和开考入口分别校验课程权限。已开始的考试可继续作答。Cache Aside 缓存课程摘要及对外展示字段，业务权益和库存由数据库判断。

```powershell
mvn test
cd frontend
npm ci
npm run build
```

停止本地服务时在项目目录执行 `docker compose stop`，已有数据会保留。

