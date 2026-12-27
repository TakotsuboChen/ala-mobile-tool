# 更新检查、跨进程强更缓存与多源测速下载

> 状态：**活跃** · 最后编纂：2026-12-27
> 一句话结论：版本缓存经 `CrossPkgMailbox/update_latest.json` 跨进程同步实现游戏冷启 0ms 秒判；APK 下载走并发 256KB `Range` 真字节测速 + `PK\x03\x04` 魔数验真 + 持续低速自动切次优源，彻底根治直连限速卡死与假 206/HTML 镜像坑。

## 1. 结论（发现）

1. **存量 `1.0.7 Fix 1 (107301)` 检测不到 `Fix 2/3` 且不强更的根因** `[V]`：
   - `1.0.7 Fix 1` 发布于 `c95d9c0`（早于修复 `Fix` 解析的 `866aa98`），其旧版 `UpdateChecker.parseVersionCode` 不认识 `Fix N` 后缀、末位固定补 `0`，把 `v1.0.7-Fix-2` 解析为 `107300 <= 107301`，误判“已是最新版本”，模块不弹窗、游戏 `ForceUpdateGate` 不拦截。
   - `1.0.7 Fix 2 (107302)` 及以后已修复 `Fix N` 解析，但存量 `1.0.7 Fix 1` 客户端代码不可热更；只有当后续 GitHub Release tag 在旧解析器下算出 `> 107301`（例如升级至 `v1.0.8` → `108300`）时，存量 `Fix 1` 才会自动触发强更。
2. **模块与游戏进程的 `SharedPreferences("update_prefs")` 互相隔离** `[V]`：
   - 旧注释误认为两进程读写同一份 `update_prefs`，实际各自读写自己包名私有目录。模块 App 查出新版本后，游戏冷启读不到该缓存，只能等后台公网检查回来才 `revokeActiveFeatures()`（断网则漏拦）。
   - 现改为 `ForceUpdateGate.recordLatestVersionCode` 同步原子写入跨包信箱 `update_latest.json`（`/sdcard/Android/media/com.Takotsubo.AlamobileFormula/update_latest.json`），游戏冷启取 `max(local_prefs, mailbox)`，实现 0ms 零 Hook 拦截。
3. **GitHub API 镜像与 Release APK 下载镜像的可用集合并不相同** `[V]`（2026-12-27 实测）：
   - **API 有效源**：`api.github.com`、`gh-proxy.com`、`edgeone.gh-proxy.com`、`gh.catmak.name`（远端手机日志稳定 200）、`tvv.tw`；`ghproxy.monkeyray.net` 手机端高频 `FAIL` 已移除；`fastgit.cc` 对 API 返回自有 HTML `404`（会误导旧逻辑判 `NoUpdate`），`github.ednovas.xyz` 对 API 返回 `403`。
   - **APK 下载有效源（均实测返回 `206` + `PK\x03\x04`）**：`edgeone.gh-proxy.com`、`gh-proxy.com`、`cdn.gh-proxy.com`、`hk.gh-proxy.com`、`fastgit.cc`、`tvv.tw`、`github.ednovas.xyz`、`github.com` 直连。
   - **已失效/陷阱源**：`ghproxy.net`、`ghproxy.com`、`ghfast.top` 超时或关停；`gh.catmak.name`、`ghproxy.imciel.com` 对 APK 返回 `403` HTML；`gh-proxy.org`、`v4.gh-proxy.org` 返回 `206` 且 TTFB `0.44–0.55s`，随后 `0 B` 卡死至超时。
4. **APK 测速必须拉真字节并验魔数，下载期须有低速切源** `[V]`：
   - 仅测 `HEAD`/TTFB 会选中 `gh-proxy.org` 这类 0B 卡死源或 200 HTML 拦截页；
   - 国内直连 `github.com` → `objects.githubusercontent.com` 常不断连但限速几十 KB/s，不触发 `connectTimeout`/`readTimeout`，仅靠断流切源永远不会换线。

## 2. 依据（研究）

- **远端用户 `vivo V2405A`（Android 16 / `1.0.7 Fix 1` `9f63b36`）合并日志（2026-12-26 ~ 2026-12-27）** `[V]`：
  - 模块与游戏进程多次打印 `src api.github.com → OK` / `startup check channel=0 → HasUpdate`，但零 `ForceUpdateGate` 拦截日志，游戏正常安装全部 Hook。
  - 核对 `git show 9f63b36:.../UpdateChecker.kt`：`parseVersionCode` 返回 `major*100000 + minor*10000 + patch*1000 + stage*100 + sequence*10`（末位恒 `0`），将 `v1.0.7-Fix-2` 算出 `107300 <= 107301`。
  - 同一份日志中 `ghproxy.monkeyray.net` 超过 70% 请求返回 `FAIL`。
- **2026-12-27 并发 `curl -L -r 0-65535` 实测 `v1.0.7-Fix-2` APK（5,245,133 B）与 `/releases/latest` API** `[V]`：
  - APK 实测：`gh-proxy.com` (`504b0304`, `206`, `0.58s`)、`github.com` (`504b0304`, `206`, `0.89s`)、`fastgit.cc` (`504b0304`, `206`, `0.89s`)、`edgeone.gh-proxy.com` (`504b0304`, `206`, `0.94s`)、`cdn.gh-proxy.com` (`504b0304`, `206`, `0.99s`)、`hk.gh-proxy.com` (`504b0304`, `206`, `1.38s`)、`tvv.tw` (`504b0304`, `206`, `1.38s`)、`github.ednovas.xyz` (`504b0304`, `206`, `1.52s`)；`gh-proxy.org` / `v4.gh-proxy.org` 均为 `206 0 ttfb=0.44~0.55s tot=6.00s ERR`；`gh.catmak.name` / `ghproxy.imciel.com` 为 `403 magic=3c21444f`。
  - API 实测：`gh-proxy.com` (`200`, `0.39s`)、`edgeone.gh-proxy.com` (`200`, `0.62s`)、`hk.gh-proxy.com` (`200`, `0.63s`)、`api.github.com` (`200`, `0.82s`)、`tvv.tw` (`200`, `0.95s`)；`fastgit.cc` 返回 `404 size=9379 NO_JSON`。

## 3. 实现（固化）

- **跨进程最新版本缓存**：
  - `CrossPkgMailbox.UPDATE_LATEST_FILE = "update_latest.json"`（`CrossPkgMailbox.kt`）；
  - `ForceUpdateGate.recordLatestVersionCode(context, code, versionName)` 写本地 `UpdatePreferences` 并单调递增原子写信箱（主线程自动转后台线程，不引用 Xposed 类）；
  - `ForceUpdateGate.evaluate` 读取 `max(local_prefs, mailbox)`，命中日志：`cached latest version hit (mailbox|local_prefs): cached=... > current=...`。
- **更新检查加固**：
  - `UpdateChecker.sources` 更新为 `api.github.com`、`gh-proxy.com`、`edgeone.gh-proxy.com`、`gh.catmak.name`、`tvv.tw`；
  - `UpdateChecker.isRealGitHubNotFound(contentType, body)` 仅放行 JSON 404 判 `NoUpdate`，代理站 HTML 404 视为源失败；
  - `OverviewPagerMiuix.kt` 与 `ForceUpdateGate.startBackgroundCheck` 统一输出 `tag=... latest=... current=... outdated=...`。
- **多源并发测速下载**：
  - `ResilientHttp.updateProbe`（`connect=3.5s, read=4s, call=4.5s`）与 `ResilientHttp.updateDownload`（`connect=10s, read=15s`）；
  - `UpdateDownloader`：并发拉 `Range: bytes=0-262143`（256 KB）+ 校验 `PK\x03\x04` 魔数 + 命中高速源（`>=300 KB/s`）或 3 个有效源后 500ms 宽限收口并 `call.cancel()` 掐断慢源；正式下载写 `.part` 并校验魔数与 `Content-Length`，含 `LowSpeedMonitor`（跳过 2s 预热后连续 5s `< 30 KB/s` 且有次优源时自动切源）；
  - `UpdateDialog.kt` 保持极简文案：`正在测速...` / `正在下载... XX%`；
  - 单元测试：`UpdateCheckerTest.kt` + `UpdateDownloaderTest.kt`。

## 4. 已否决的方案

- **串行尝试且把 GitHub 直连排第一位（旧 `UpdateDownloader`）** → 国内直连常不断流但限速 10~50 KB/s，永不触发超时切换，5 MB APK 耗数分钟 `[X]`——已改为并发 256KB 真字节测速排序 + 持续低速自动切源。不要再试。
- **仅用 `HEAD` 或 TTFB 测速选下载源** → `gh-proxy.org` / `v4.gh-proxy.org` 实测 TTFB 仅 0.44s 随后 0B 卡死，且无法拦截返回 `200`/`403` HTML 页面的代理站 `[X]`——必须真拉字节并校验 `PK\x03\x04`。不要再试。
- **把任意 HTTP 404 直接判为 `UpdateCheckResult.NoUpdate`** → `fastgit.cc` 等不支持 API 的镜像返回 HTML 404 会抢先结束竞速导致误判无更新 `[X]`——必须校验 JSON 特征。不要再试。
- **改用非标准 6 位数字 tag（如 `v1.0.7-303`）强行兼容 `1.0.7 Fix 1` 旧解析器** → 破坏 `v{A.B.C}-Fix-{N}` CI 规范且与新版严格 `^\d{6}$` 冲突 `[X]`——存量 `Fix 1` 留待后续自然升次/修订号（如 `1.0.8`）拉起。不要再试。

## 5. 待验证

- `[?]` 远端国内无梯子网络下 `UpdateDownloader` 真实测速日志（各镜像吞吐分布、是否命中低速切源）——需下一次存在更高版本触发应用内下载时从用户导出日志验证。
- `[?]` 模块 App 检出新版本后直接切入游戏时 `ForceUpdateGate` 日志是否稳定打出 `cached latest version hit (mailbox)`——需下次有新版本时实机验证。
