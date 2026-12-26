# 全局抗 TCP 半开黑洞网络层（`ResilientHttp`）

> 状态：**活跃** · 最后编纂：2026-12-25
> 一句话结论：移动端 Wi-Fi 省电 / 路由 NAT 回收 / PPPoE 瞬断常制造半开黑洞连接，旧实现中 OkHttp HTTP/2 单流超时不关死连接、`evictAll()` 放过在途死连接、轻接口混用 60s 超时以及 `HttpURLConnection` 固定 5 分钟池把偶发断连放大成持续数分钟的转圈假死；现已统一收口至 `ResilientHttp`（40s 短保活 + 15s HTTP/2 PING + 原子轮换 `ConnectionPool` + 幂等单次透明重试 + `NetworkCallback` / 前台恢复清池）。

---

## 1. 结论（发现）

1. **刷新卡死转圈的根因是客户端复用 TCP 半开黑洞连接，而非服务端故障** `[V]`：2026-12-25 `MEIZU_20`（Flyme 12 / Android 16，Wi-Fi PPPoE MTU 1492）现场实测：同机 `curl https://paddock.takotsubo.cloud/v1/health` 仅 `0.139s` 返回 `HTTP 200`，VPS 侧 `access.log` 在 `12:24:44` 后未收到任何请求、且 `ss -tn` 已无对应五元组；而手机进程 `pid=18372` 的 `fd=167` 仍停留在 `ESTAB` 黑洞状态，连续 14 个涂装 API 请求全部 `timeout`。
2. **OkHttp HTTP/2 单流读超时不会关闭死连接，`evictAll()` 也清不掉挂着在途流的死连接** `[V]`：HTTP/2 单流 `SocketTimeoutException` 仅向死 socket 发送 `RST_STREAM`（写入内核 `Send-Q` 即返回），不标 `noNewExchanges`；且 `ConnectionPool.evictAll()` 只清理 `calls.isEmpty()` 的空闲连接，只要同一死连接上还有其他在途 stream 挂着，后续每一次下拉刷新仍会被路由进同一条僵尸连接陪葬 60s。
3. **四层自愈架构彻底打破黑洞死循环** `[V]`：
   - 空闲保活由 `5 分钟` 缩至 `40 秒`（低于 OpenResty `60s` `keepalive_timeout` 与常见 NAT 回收阈值）+ `.pingInterval(15, SECONDS)` 主动探测活跃 HTTP/2 连接；
   - 按业务分级超时：轻量 JSON API（`api`）`connect=8s / read=10s / write=10s / call=15s`，与大文件上传/回源下载（`transfer`: `12s/45s/90s`）、CDN（`cdnBlob`: `6s/10s`, `cdnPreview`: `4s/5s`）、更新检查（`6s/10s/12s`）、更新下载（`12s/25s`）彻底解耦；
   - 发生非主动取消的 `IOException` 时，带 `1.5s` 防抖原子替换为全新 `ConnectionPool`（`baseClient.newBuilder().connectionPool(newPool).build()` 共享 `Dispatcher`）并异步 `evictAll()` 旧池，保证后续重试与新请求 100% 走全新 TCP；幂等 `GET`/`HEAD` 与只读 `POST /v1/liveries/downloads/check-updates` 透明重试 1 次，非幂等写操作仅轮换池不重试；
   - 模块进程经 `ConnectivityManager.registerDefaultNetworkCallback` 监听网络/链路变化立即全量轮换池，`ConfigActivity` 在后台超过 `20s` 切回 `ON_RESUME` 时驱逐空闲连接。

---

## 2. 依据（研究）

- **手机内核 `ss -tinp`（`MEIZU_20`，2026-12-25 12:26）** `[V]`：
  - 僵尸 HTTP/2 连接 `fd=167`：`ESTAB 0 1762 [::ffff:192.168.50.142]:46040 -> [::ffff:8.134.50.222]:443`，`rto:58368 backoff:8 mss:64 cwnd:1 bytes_acked:1118 bytes_received:8790 lastrcv:122280 busy:108992ms unacked:4 retrans:1/8 lost:4 notsent:1365`；`tcp_mtu_probing=1`。
  - 旧 `HttpURLConnection` 连接 `fd=118`：`CLOSE-WAIT 25 0 ...:46028 -> 8.134.50.222:443`，空闲 60s 收到服务端 FIN。
- **手机 `logcat --pid=18372`** `[V]`：`12:25:57.046`–`12:26:05.370` 连续 14 条 `W LiveryClient: ... failed: timeout`（对应 `12:24:57`–`12:25:05` 发起的多批刷新各等满 `readTimeout=60s`）。
- **VPS `8.134.50.222` 侧对照** `[V]`：`/opt/1panel/www/conf.d/paddock.takotsubo.cloud.conf` 开启 `http2 on;`；`access.log` 在 `12:24:44` 收到 `MEIZU_20` 首批 4 条请求全部 200 后，至 `12:26:24` `curl` 之前零请求到达，证实全部卡死在手机半开连接上。
- **JVM 单元测试（`ResilientHttpTest.kt` + `LiveryOptimizationTest.kt`）** `[V]`：`:app:testDebugUnitTest` 24/24 PASS（模拟 `SocketPolicy.NO_RESPONSE` 黑洞超时 → 自动轮换池 → 新连接透明重试 200 OK；非幂等写请求轮换池且仅发 1 次；突发防抖与强制轮换验证通过）。

---

## 3. 实现（固化）

- **核心基础设施**：`app/src/main/kotlin/tools/alamobile/mod/net/ResilientHttp.kt`（`RotatableClient`、`api`/`transfer`/`cdnBlob`/`cdnPreview`/`updateCheck`/`updateDownload`、`installNetworkMonitor`、`onAppBackgrounded`/`onAppResumed`）；`app/src/main/AndroidManifest.xml` 新增普通权限 `ACCESS_NETWORK_STATE`。
- **接入客户端**：
  - `LiveryClient.kt`：全部 JSON API 切 `ResilientHttp.api`（GET 与 `check-updates` 幂等重试，写操作不重试）、上传与非 CDN 回源下载切 `ResilientHttp.transfer`、CDN 拉取切 `cdnBlob`/`cdnPreview`（失败轮换池立即回落保底源）。
  - `PaddockClient.kt`：`getJson`/`postJson`/`putJson`/`fetchAvatar` 切 `ResilientHttp.api`，`uploadAvatar` 切 `ResilientHttp.transfer`，彻底替换原 `HttpURLConnection`。
  - `UpdateChecker.kt` / `UpdateDownloader.kt`：切 `ResilientHttp.updateCheck` / `ResilientHttp.updateDownload`。
- **生命周期与 UI 兜底**：
  - `App.kt`（模块进程 `onCreate`）调用 `ResilientHttp.installNetworkMonitor(this)`；
  - `ConfigActivity.kt` 的 `LifecycleEventObserver` 在 `ON_STOP`/`ON_RESUME` 分别调用 `onAppBackgrounded()`/`onAppResumed()`；
  - `LiveryMainScreen.kt` `loadInitial()` 与 `LeaderboardViewModel.kt` `reloadBoard()` 补齐 `try/finally` 复位 `loading`/`isRefreshing`。
- **日志特征串**：`ResilientHttp: [api] rotated connection pool (...)`、`ResilientHttp: [api] GET ... failed (...), retrying on fresh pool`、`ResilientHttp: default network callback installed`。

---

## 4. 已否决的方案

- **[X] 仅对现有 `OkHttpClient` 调 `connectionPool.evictAll()` 而不轮换池**：`RealConnectionPool.evictAll()` 只关闭空闲连接，HTTP/2 死连接只要挂着其他并发未超时的 stream 仍保留在池中，新刷新继续钻进死连接。改用原子替换新 `ConnectionPool`（共享 `Dispatcher`）+ 异步清旧池。不要再试。
- **[X] 让 `PaddockClient` 继续保留 `HttpURLConnection`**：Android 内置 `HttpURLConnection` 固定 5 分钟 Keep-Alive 池，无法配短保活/PING/主动轮换；模块已正式依赖 `okhttp 4.12.0`（游戏进程同 dex 可用），统一走 `ResilientHttp` 更干净且无额外体积。不要再试。
- **[X] `lastRotateAtMs` 初始值用 `0L` 且仅靠 `try { SystemClock.elapsedRealtime() } catch` 判断 JVM 测试环境**：Android JVM 单测（`returnDefaultValues=true`）中 `SystemClock.elapsedRealtime()` 不抛异常直接返回 `0L`，导致 `now - prev = 0 < debounceMs` 误拦截首次轮换。改为 `Long.MIN_VALUE` 哨兵且 `rt > 0L` 才采信，否则回落 `System.nanoTime() / 1_000_000L`。不要再试。

---

## 5. 待验证

- `[?]` 真机长期弱网 / Wi-Fi↔5G 频繁切换 / 息屏久置后切回模块的实际自愈命中率（需观察模块日志中的 `ResilientHttp: ... rotated connection pool` 与 `retrying on fresh pool` 实机记录）。
