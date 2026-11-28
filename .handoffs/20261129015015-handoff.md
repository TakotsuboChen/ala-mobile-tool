# HANDOFF — 读全文再开始干活

生成时间: 2026-11-27T12:35:00+08:00 · Git HEAD: `c4a245b`（姊妹仓 `../ala-mobile-paddock` HEAD 为 `5db32ac`，工作切片 `0e86912`）
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `ala-mobile-tool` `main` @ `c4a245b`；姊妹仓 `ala-mobile-paddock` @ `5db32ac`（即将另有 handoff 提交）[V]
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `c4a245b`——HEAD 必是本次 handoff 提交，其 parent 才是文档记录的 SHA
- 待重探的 [?]: 见 §5
- 先读: 本次服务端全部 2.0.0 重构详情见 **`../ala-mobile-paddock/CLAUDE.md`** 与 **`../ala-mobile-paddock/HANDOFF.md`**（参考源码 `references/new-api` 已在 `.gitignore` 下保留供随时对照）

## 1. 当前目标
**模块端（本仓）无代码改动**，`references/` 下已克隆 `QuantumNous/new-api` 供参考（不入 git）。
本轮全部实质工程工作位于**姊妹仓 `../ala-mobile-paddock`**：全盘参照 NewAPI 以 **Go 1.26 + React 19 + TypeScript + Rsbuild + Tailwind CSS 4** 重构围场服务端与管理控制台，保持与模块端 `/v1/*` 契约及既有 Postgres 数据 100% 兼容，完成全链路验证后已直接部署上线 **`paddock-api:2.0.0`**。

## 2. 已验证状态 — 工作实际停在哪
- [V] **本仓（`ala-mobile-tool`）**：模块源码与模块端行为未改；[c4a245b] 更新 `CLAUDE.md`「Sister repository」段为 `2.0.0` Go 1.26 + React 19 描述（移除失效的 Rust/axum/sqlx/askama 路径与约束）；同步更新记忆 `paddock-deploy-chain-local-build`；`references/new-api` 已就位且 `.gitignore` 已忽略 `/references/`。
- [V] **姊妹仓（`ala-mobile-paddock`）**：
  - 工作切片 [0e86912]：清理 Rust（`Cargo.*`、`paddock-api/`），新增 Go 1.26 后端、嵌入式迁移 `0014_admin_sessions_v2.sql`、React 19 SPA（`web/`）及多阶段 `Dockerfile`（`paddock-api:2.0.0` 镜像 55.3 MB）。
  - 固化切片 [5db32ac]：新建 `CLAUDE.md`，更新 `README.md` / `CHANGELOG.md`（`2.0.0`）。
  - 验证全通过（全新 shell 退出码均为 0）：前端 `tsc -b` + `oxlint` + `rsbuild build`（2.12s，805.3 kB gzip）；后端 `go vet` + 临时 Postgres 17 `go test -p 1 -count=1 ./...`；本地容器新库/模拟 `_sqlx_migrations` 旧库升级全通。
- [V] **生产部署（`https://paddock.takotsubo.cloud`）**：
  - 升级前 Postgres 全量备份至 VPS `~/paddock/backups/backup-pre-2.0.0-20261127122312.dump`（2.3 MB）；仅更新 `~/paddock/.env` `PADDOCK_IMAGE=paddock-api:2.0.0`；`deploy/docker-compose.vps.yml` 与线上零差异。
  - 库表数据与 `Takotsubo` 管理员（`$argon2id$`、`auth_version=1`）及 22 项 `configs` 完整保留；线上 `/v1/health` (`2.0.0`)、`/v1/leaderboard/*`、`/v1/driver/*`、`/v1/avatar/*`、`/qq/`、`/tg/`、`/api/status`、`/api/public/overview` 与 React SPA 静态资源全部 200，已承接真实 `/qq/webhook`。
- 工作区: 仅余待提交的 `HANDOFF.md` 与 `.handoffs/20261127123428-handoff.md`。

## 3. 决策与理由
- **零感升级策略** [V]——迁移检测 `_sqlx_migrations`（1–13）自动跳过并追加 `0014`，兼容 Rust `argon2id` 密码哈希与既有 `configs.bot_message_rules`，模块 `ala-mobile-tool` 零改动即可直连 2.0.0。
- **NewAPI 双级刷新认证 + 预压缩防二次 gzip** [V]——15m JWT + 30d 轮换 Refresh Cookie 替代旧 Cookie 会话；`gzip.Gzip` 放进 `r.NoRoute` 且以 `!serveFS.Exists` 守卫（见 `../ala-mobile-paddock/CLAUDE.md`）。

## 4. 失败的尝试 — 不要再试
- 本轮 Go/React 重构与容器部署避坑已沉淀至 `../ala-mobile-paddock/HANDOFF.md` §4（`controller_test` 拆包防循环引用、Tailwind 4 CSS 导入、`NoRoute` 防二次 gzip、`curl | head` SIGPIPE 与 `ssh heredoc docker exec -i`）。
- 上一轮（2026-11-18，Rust 时代构建性能研究，已随 2.0.0 下线作废）失败尝试归档在 `.handoffs/20261127123428-handoff.md` §4。

## 5. 已知坑
- ⚠️ **线上管理台实登与群 Bot 互动待现场复验** [?]——无 `Takotsubo` 明文密码故线上未实登后台；`/qq/`、`/tg/`、实时 `/qq/webhook` 与本地容器登录均已通过，待用户网页实登并观察群指令响应。
- ⚠️ **继承项（本仓与跨仓，仍未复核）[?]**：`cacheKey = avatarUrl` 改 URL 形态会让全量头像缓存失效；`AVATAR_SIDE = 256` 双处（`../ala-mobile-paddock/service/avatar_migrate.go` 与 `AvatarCompress.kt`）；61 个 `avatar_version = 1` 异常值；VPS 时钟慢 3 分钟 / 魅族 20 IP 会变（`.142`↔`.123`）；`best_laps` 是物化快照须重算。
- （已解决 `[V]`：原 §5 中「Rust/Docker BuildKit fat LTO 构建 2 分钟瓶颈」已随服务端改 Go 1.26 多阶段构建彻底解决。）

## 6. 下一步（有序）
1. **（待你验收）Paddock 2.0.0 控制台与群 Bot 复核**：访问 `https://paddock.takotsubo.cloud` 用原有 `Takotsubo` 账号登录管理台体验新版页面与功能，并在群内观察 Bot 指令/播报表现。
2. **（待你决定）模块侧与发布决策**：模块端 `1.0.5 Alpha 1` / `105110` 历史待办仍在 `.handoffs/20261117152346-handoff.md` §6（120FPS 刷新率层 / LogExporter 段缺失 / TG 播报提示 / 应用调教回写 / `dev`/`staging` 变体），以及 paddock 是否补打 `v2.0.0` tag——均未动，由你定夺。

## 7. 留给用户的开放问题
- Paddock `2.0.0` 新控制台（NewAPI 风格）界面或功能上是否有需要微调的地方？是否需要同步给 `ala-mobile-paddock` 打 `v2.0.0` tag？
- 模块侧历史待办（如 `1.0.5 Alpha 1` 遗留项或发版时机）下次要从哪一项继续？
