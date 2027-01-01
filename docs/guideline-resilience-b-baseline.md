# B 阶段：超时、并发、引用严格校验与同环境负载基线

关联票：#151（规格 #143 下实施票 B）。前置：PR #142（`08aef45`）与 PR #156（A，`c631f80`）已合并进 `main`，B 分支 `feat/guideline-resilience-b` 基于 `c631f80`。

## 1. 同环境基线测量口径（改动前后完全一致）

- 负载脚本：`HRIP_Backend_match/guideline-mvc-test/src/test/java/com/ruoyi/test/GuidelineResilienceBenchmark.java`（同一文件、同一参数直接调用 `GuidelineService.askPreset` + `FactoryPresetModelClient`）。
- 本机替身：JDK `HttpServer` 绑定 `127.0.0.1` 随机端口（`/v1/chat/completions`），**不连接外网、不连接 MySQL/Redis/FISCO-BCOS，不调用真实模型**。
- 客户端超时固定：`connectTimeout=200ms`、`readTimeout=400ms`。改动后 5 参客户端构造器的总超时取 `max(DEFAULT_TOTAL_TIMEOUT_MILLIS=5000ms, connect+read)`，因此客户端超时口径与改动前一致；差异只来自 `GuidelineService` 新增的并发/排队/总预算控制。
- 场景：
  1. `fast-stub(2ms)`：替身延迟 2ms，并发 1 / 4 / 8 / 16，每档 200 次请求（改动前无并发/队列上限，改动后为默认并发 4、队列 8、总预算 5000ms）。
  2. `slow-stub(200ms)`：替身延迟 200ms，并发 8 / 32，每档 192 次请求。
  3. `stall-stub(4000ms)`：替身延迟 4000ms，16 个并发调用方同时发起，随后替身恢复正常，测量全部调用结束时间、非成功率、峰值在途、恢复首调耗时与容量释放。
- 运行环境：Windows 10 10.0，Oracle Java 11.0.2，12 逻辑核，单机 loopback，进程内 `GuidelineService`（内存 `ConcurrentHashMap`）。单机非独占执行，数据仅用于同环境相对比较，不外推生产容量。

## 2. 改动前（基线提交 `c631f80`）实测原始数据

| 场景 | 并发 / 样本 | RPS | mean_ms | p50_ms | p95_ms | p99_ms | max_ms | 替身峰值在途 peakStubInFlight | 非成功 nonSuccess |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| fast-stub(2ms) | c=1, n=200 | 64.5 | 15.46 | 15.48 | 17.20 | 17.94 | 17.96 | 1 | 0 |
| fast-stub(2ms) | c=4, n=200 | 359.7 | 10.69 | 13.59 | 16.97 | 17.26 | 17.65 | 4 | 0 |
| fast-stub(2ms) | c=8, n=200 | 921.1 | 6.94 | 5.33 | 20.26 | 22.14 | 23.36 | 8 | 0 |
| fast-stub(2ms) | c=16, n=200 | 995.4 | 13.74 | 13.53 | 28.35 | 32.73 | 34.32 | 16 | 0 |
| slow-stub(200ms) | c=8, n=192 | 36.1 | 219.38 | 218.38 | 231.60 | 232.95 | 235.73 | 8 | 0 |
| slow-stub(200ms) | c=32, n=192 | 141.1 | 224.68 | 228.32 | 233.30 | 235.70 | 236.16 | 32 | 0 |

改动前挂起场景（`stall-stub(4000ms)`，16 callers）：
- `allDone_ms=419`、`success=0`、`nonSuccess=16`、`peakStubInFlight=16`、`peakJvmThreads=57`、`baseJvmThreads=41`、`recoverStatus=SUCCESS`、`recoverFirstCall_ms=4`、`capacityReleased_ms=-1`、`endJvmThreads=56`、`endStubActive=0`、`clientAborts=16`。

## 3. 改动后（默认并发=4、队列=8、服务总预算=5000ms）实测数据

| 场景 | 并发 / 样本 | RPS | mean_ms | p50_ms | p95_ms | p99_ms | max_ms | 替身峰值在途 peakStubInFlight | 非成功 nonSuccess（均为 `OVERLOADED`） |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| fast-stub(2ms) | c=1, n=200 | 64.4 | 15.51 | 15.54 | 17.30 | 18.13 | 18.23 | 1 | 0 |
| fast-stub(2ms) | c=4, n=200 | 285.2 | 13.41 | 15.31 | 17.27 | 20.56 | 21.36 | 4 | 0 |
| fast-stub(2ms) | c=8, n=200 | 307.4 | 24.93 | 29.69 | 33.16 | 35.96 | 43.98 | 4 | 0 |
| fast-stub(2ms) | c=16, n=200 | 399.3 | 28.05 | 36.74 | 48.84 | 50.38 | 50.55 | 4 | 50（OVERLOADED，150 次 SUCCESS） |
| slow-stub(200ms) | c=8, n=192 | 17.9 | 439.02 | 445.49 | 460.79 | 463.71 | 463.80 | 4 | 0（192 次全 SUCCESS） |
| slow-stub(200ms) | c=32, n=192 | 47.8 | 237.19 | 0.02 | 689.26 | 690.91 | 691.87 | 4 | 120（OVERLOADED，72 次 SUCCESS） |

改动后挂起场景（`stall-stub(4000ms)`，16 callers）：
- `allDone_ms=1214`、`success=0`、`nonSuccess=16`、`peakStubInFlight=12`、`peakJvmThreads=41`、`baseJvmThreads=17`、`recoverStatus=SUCCESS`、`recoverFirstCall_ms=3`、`endStubActive=0`、`clientAborts=12`。
- 服务自身资源计数：`activePresetModelCalls=0`、`queuedPresetModelCalls=0`（`maxPresetConcurrency=4`、`maxQueueCapacity=8`、`totalPresetTimeoutMs=5000`）。
- 关于 `peakStubInFlight` 与 JVM 线程回落的口径说明：
  - 替身用 `Thread.sleep(delay)` 模拟延迟，**不主动感知客户端提前 `disconnect()`**；睡眠中的 handler 线程即使收到对端 RST/EOF 也要睡满 4000ms 才退出。因此 stall 时 `endStubActive` 在测量尾部已归零（`endStubActive=0`），而改动后 `clientAborts=12`（12 次触达模型并在 400ms 被客户端中断，其余 4 次因队列满直接 `OVERLOADED` 未触达模型，替身命中总数减少）。
  - `capacityReleased_ms=-1` 是基准脚本用「JVM 线程数回落到 base+5」作为判据造成的假象：替身 `Executors.newCachedThreadPool()` 的核心空闲线程 60 秒才回收，不能当作模型客户端资源泄漏。**模型客户端连接与 worker 容量释放**由以下精确证据单独证明：
    1. `activePresetModelCalls=0`、`queuedPresetModelCalls=0`（服务侧在途/排队模型任务归零）；
    2. `FactoryPresetModelSocketTimeoutTest` 用裸 `ServerSocket` 在收到超时后观测到对端 TCP 关闭（EOF），`openSockets` 归零；
    3. `GuidelinePresetConcurrencyTest` 与 `GuidelinePresetResilienceMvcTest` 验证故障结束后队列清空、容量释放，同一 service/client 再次调用立即返回 `SUCCESS`。

## 4. 结果解读（诚实结论：未确定部署阈值，不宣称「性能通过」）

- **并发与排队上限按预期生效**：`peakStubInFlight` 从改动前最高 16/32（stall 时触达 16 个上游连接）压到 ≤4（严格等于模型并发上限 4）；突发超出「并发 4 + 队列 8 = 12」的部分快速返回 `OVERLOADED`（`answer=null, citations=[]`），不继续堆积线程或上游连接。
- **吞吐与尾延迟是有代价的**：把无上限的并发压到 4 后，高并发下的完成吞吐（fast-stub c=16：995.4 → 399.3 RPS）和服务端排队延迟（slow-stub c=32 的 p95 233.30 → 689.26ms，且 120/192 请求被拒为 OVERLOADED）按预期交换了上游资源保护。slow-stub c=8（并发数 8 > 上限 4，队列长度 4 ≤ 队列上限 8）无拒绝但 p95 从 231.60ms 升至 460.79ms，原因是排队等待模型槽位。
- **总等待预算**：`GuidelineService` 总预算（默认 5000ms，覆盖排队+执行）与服务端 `future.cancel(true)` + 中断 + HTTP 客户端 deadline watchdog 主动 `disconnect()` + 按剩余预算收敛 `connectTimeout`/`readTimeout` 配合，在 4000ms 挂起故障下使 16 个调用在 1214ms 内全部以失败状态返回（0 个 SUCCESS，无伪造回答），并在故障消除后 3ms 内恢复成功问答。独立原始 TCP 测试另验证 watchdog 在响应头永久不返回时仍能截止并使对端观察到连接关闭。
- 上述并发数（4）、队列长度（8）和总预算（5000ms）为保守默认值（可用 `GuidelineService` 构造器参数或 `GUIDELINE_PRESET_TOTAL_TIMEOUT_MS` 配置），**未经部署目标阈值确认，不声称满足生产容量或性能验收**。

## 5. 相关隔离测试命令

```powershell
# 后端全量单测（CI 对齐）
Push-Location HRIP_Backend_match
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -B test
Pop-Location

# 隔离 MVC 端到端测试（不起默认 ruoyi-admin、不连 DB/Redis/链）
& 'D:\tools\apache-maven-3.9.9\bin\mvn.cmd' -o -f HRIP_Backend_match/guideline-mvc-test/pom.xml test
```
