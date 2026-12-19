# 本版修复说明

本版只修复 JMeter 全链路压测工程，不修改 ExamForge 后端业务代码。

## 已确认的问题

旧版 `submit-flow.jmx` 将 `Wait until all candidates have started` 的 `SyncTimer` 直接放在 Thread Group 下。JMeter 的 Timer 按作用域生效，Thread Group 级 Timer 会作用于该线程组范围内的采样器，而不是只作用于它在 XML 中后面出现的步骤。这会让本来应该在 Ramp-up 期间逐步发出的请求被同步，造成登录/考试列表突发请求。

旧版 Thread Group 的 `on_sample_error=continue` 还会让登录失败的线程继续访问 `/api/candidate/exams`。JSON 提取器在登录失败时会使用 `TOKEN_MISSING` 默认值，后续请求携带无效 Bearer token，于是产生连锁 403。

## 本版调整

1. 删除 Thread Group 级全局 SyncTimer。
2. 将“全部成功开考用户等待屏障”放入 `IfController` 内的独立 GenericController，只作用于一个内部 JSR223 barrier sampler，不再影响登录、列表和开考接口。
3. 将 full 计划的 `on_sample_error` 改为 `stoptest`：任意 HTTP 断言失败就停止整个测试，避免无效 JWT 请求级联和不完整用户在同步屏障中互相等待。
4. `summarize-results.ps1` 将内部 barrier 样本与 HTTP 请求分开统计，不把它算进 HTTP 请求数或 HTTP TPS。
5. `run-loadtest.ps1` 只有在 HTTP 零错误且 barrier 样本数等于虚拟用户数时才执行 MySQL/RocketMQ 最终核验；失败运行仍会先生成已有 JTL 汇总。

## 运行前提醒

- 本版没有执行真实 JMeter 压测；已完成 JMX XML/HashTree 结构静态校验。
- 当前 `config/exam-id.txt` 保留上传工程中的考试 ID `7`。
- 先检查考试 ID 7 对 `loadtest1001..loadtest2000` 是否已经产生 `exam_attempt`。如果已有记录，必须创建新压测考试或重新准备测试环境，不能复用同一考试和账号。
- 建议首次运行使用 `-StartGroupSize 50 -SubmitGroupSize 50`，并保留 `-Ramp 300`。不要再传 `-SyncGroupSize`，以免同时覆盖两个阶段的分组参数。
