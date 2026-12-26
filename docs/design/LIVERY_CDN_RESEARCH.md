# 涂装市场低成本存储与 CDN 分发架构研究（Cloudflare R2 + EdgeOne / ESA / 商业 CDN）

> 状态：**活跃（已上线并通过 `liveries19` 25-VIP 预热与 `liveries29` 核心 L2 锚点纯完整 `GET` 双轨保活实测）** · 最后编纂：2026-12-20
> 一句话结论：采用 **Cloudflare R2（私有桶，APAC）作零出站费源站 + 腾讯云 EdgeOne 免费版作中国大陆主力分发 + 本地 Garage 仅承接草稿暂存与 `3 GiB` 有界应急热备 + 上线 `publishing` 驱动 `NationwidePublishWarmSession` 扫完全网 ~23–24 VIP + 平时以 `6` 个三网正交 × 跨大区核心 L2 锚点纯完整 `GET` 双轨保活（`15m` 金丝雀抢救 + `6h` 慢扫兜底）**；`liveries29` 首轮线上完成 `3576/3576`（`failed=0`），一次性救回 `787` 个已冷掉副本并将冷包拉回 `5.6–9.8 MB/s`。
> **相关文档**：[`LIVERY_DESIGN.md`](LIVERY_DESIGN.md)、[`AVATAR_OSS.md`](AVATAR_OSS.md)、[`PADDOCK_PLAN.md`](PADDOCK_PLAN.md)
> **证据图例**：`[V]` 官方一手文档 / 源码实证 · `[?]` 需实测观测项 · `[X]` 已证伪或被否决方案

---

## 1. 结论（发现）

### 1.1 本项目真实负载特征决定了方案适配度 `[V]`

涂装市场并非“几十 MB 单个大压缩包”模式，其对象粒度、缓存语义和客户端下载行为均天然利好免费边缘分发与增量切域：

1. **单文件体积严格受控（非大包分发）**：
   - 预览图 `liveries/previews/{uuid}_{ver}.jpg` 为 `256×256` JPEG（单张 ~15–25 KB），客户端 `LiveryClient.kt` 带 `100 MB` 磁盘 LRU（`livery_previews_256`）与内存缓存去重。
   - 密文涂装 `liveries/blobs/{uuid}_{ver}.aliv` 经 `service/livery_png.go` 严格规范化至 `≤ 2 MiB` PNG，再由 `service/livery_crypto.go` 封装 `42 B` 头尾（`14 B` 头 + `12 B` Nonce + `16 B` GCM Tag），单文件体积极大概率落在 **`0.3–2.0 MB`** 区间，远低于 EdgeOne 免费版社区实测的约 `10 MiB` 单文件限速阈值。
2. **全量不可变 + 客户端增量复用（切域名零重复下载）**：
   - 两类对象均将版本号嵌入 Key（`{uuid}_{ver}`），服务端响应 `Cache-Control: public, max-age=31536000, immutable`。
   - **关键红利**：`LiveryClient.kt` 下载 `.aliv` 时按 **`(blob_sha256, blob_size)`** 做跨包/跨版本本地复用（`localBlobIndex`），而非依赖 URL 当缓存键；且 `downloadBinary` 原生支持服务端 `302 Found` 绝对地址跳转（OkHttp `followRedirects(true)` 跨主机自动剥离 `Authorization`）。⇒ **随时热切 `.aliv` 的 CDN 域名，不需要发新版客户端，存量用户已下载涂装 0 失效、0 重复流量**（仅 `256px` 预览图以 `sha256(rawUrl)` 作键，切换 `cover_url` 域名时会触发一次轻量级缓存重建）。
   - 客户端在 `LiveryClient.kt` 中采用 **`MAX_PARALLEL_BLOB_DOWNLOADS = 6` 并发下载**（含上传侧 `LiveryUploadScreen` `Semaphore(5)` 前置并发上传），并通过放宽的 CDN 卡顿兜底阈值（`5_000 ms / 100_000 B/s`、预览 `4_000 ms / 32_768 B/s`）兼顾并发提速与避免把正常的 `~3s` EdgeOne 冷回源误判切回 VPS；单文件 `0.3–2.0 MB` 远低于 `10 MiB` 免费版限速线。
3. **300 GB / 500 GB / 1 TB 量级的请求数临界点**：
   - 按单套均值 15 个槽位（约 15 MB `.aliv`）+ 浏览列表预览加载估算：`500 GB` 月分发 ≈ 3.3 万次整包级消耗（约 50 万次 `.aliv` GET）+ 100–250 万次 `256px` 预览图 GET ⇒ **月 HTTPS 请求总量约 150–350 万次**，刚好在各大商业 CDN 免费 HTTPS 请求包（阿里 500 万、腾讯 300 万、多吉云 200 万）的临界线附近；一旦迈向 `1 TB/月`，必须同时精算 HTTPS 请求费。

---

### 1.2 源站层全谱评估 `[V]`

| 源站方案 | 存储单价 | 出站 / 回源流量费 | 操作费 | 国内可用性与本项目适配结论 |
|---|---|---|---|---|
| **Cloudflare R2（Standard）** | **前 10 GB/月免费**；超额 `$0.015/GB/月`（20 GB ≈ ¥1.1/月，30 GB ≈ ¥2.2/月） | **Egress 永久 `$0/GB`**（无论回源谁均免费） | A 类写 100 万/月免费（超 `$4.50/百万`）；B 类读 1000 万/月免费（超 `$0.36/百万`）；删除免费 | **首选唯一源站**。建桶选 `apac` Location Hint；必须绑定外币卡/PayPal（已具备）。**禁用 `pub-*.r2.dev`**（国内长期存在 SNI 丢包与官方限流），应走 **S3 私有桶鉴权回源** 或 **Custom Domain**。 |
| **阿里云 OSS（现状）** | 本地冗余约 ¥0.12/GB/月；同城冗余 ¥0.15/GB/月 | 直连外网 **¥0.50/GB**（闲时 ¥0.25）；回源国内 CDN/ESA 仍收 **¥0.15/GB** | GET ¥0.01/万次 | **头像/文档继续留用，涂装迁出**。直连 500 GB ≈ ¥200+/月；即便前挂 CDN，冷缓存与防刷穿透仍会产生高额回源费（仅非中国内地 OSS 回源海外 CDN 免收）。 |
| **腾讯云 COS** | 标准存储约 ¥0.118/GB/月 | 外网 ¥0.50–0.60/GB；回源腾讯 CDN / EdgeOne 收 **¥0.15/GB** | 读写请求单独计费 | **不作涂装源站**。与 EdgeOne/腾讯 CDN 联动仍需支付 `¥0.15/GB` 回源流出费，经济性明显弱于 R2 私有桶回源。 |
| **多吉云云存储** | **0–10 GB 免费**；超额 ¥0.003/GB/日（≈ ¥0.09/GB/月） | **内置融合 CDN 回源免费**（仅 SDK 直出收 ¥0.50/GB） | 无独立回源流量费 | **纯国内一体备选**。底层复用阿里/腾讯/华为云，免跨境上传；但若数据在 R2、只用其融合 CDN 回源则兼顾零源站锁定与低单价。 |
| **缤纷云 Bitiful S4** | **前 50 GiB 免费**；超额 51–1000 GB ¥0.065/GB/月 | 免费仅含 10 GB/月（日限 5 GB）；内置 CDN 与 S4 均单独计费 | 免费仅 10 万次/月，超额 CDN 请求 ¥0.035/万次（闲时 ¥0.02） | **不推荐作数百 GB 主力**。免费请求门槛极低（10 万次对数百 GB 涂装几乎一两天用完），超额后综合成本不占优。 |

---

### 1.3 分发层全谱评估 `[V]`

| 分发方案 | 免费额度 / 单价 | 域名 / 备案要求 | 回源 R2 方式 | 防盗刷与封顶能力 | 风控红线、限速实测与定位结论 |
|---|---|---|---|---|---|
| **腾讯云 EdgeOne 免费版** | **0 元长期有效**；安全加速流量与请求数**不限量**，**0 超额付费** | 支持 **CNAME 接入**（仅配子域名，不动主域名 NS）；大陆节点需备案（`takotsubo.cloud` **已备案**） | **原生支持 S3 兼容私有桶（AWS SigV4）**；填入 `<bucket>.<account>.r2.cloudflarestorage.com` + 只读 Token 即可闭桶回源 | 规则引擎支持「忽略所有参数」Cache Key、长 TTL、单 IP 限频与基础 WAF；**不支持用量封顶与源站 IP 表** | **起步主力首选，但必须配冷备热切**。① 限量内测需兑换码（已确认可获取）；② 使用说明第 2–3 条明确不提供「高比例图片、音视频、游戏安装包」业务，保留限流/停用权；③ 无 SLA，社区实测单文件 >10 MiB 限速 ~500 KB/s、高并发易 429（本系统 `≤2 MB` 切片不易撞单文件限速，但纯资源站命中高比例图片条款风险长期存在）；④ **腾讯云账号其他产品欠费会连带隔离免费版**。 |
| **阿里云 ESA 免费版（国内站 / 国际站 Entrance）** | 0 元购/续费，流量与请求不计费；国际站 Entrance 发帖解锁内地加速 | 支持 NS / CNAME 接入，**不支持子域名直接作独立站点**；每 UID 限 1 免费站；内地加速需备案 | 支持 S3 兼容模式源站 + 自定义回源 Host/SNI | 基础安全防护；免费版规则条数受限（回源规则 5 条） | **仅作冷备应急，不可独挑主下载**。① 官方明示「峰值带宽和单请求速率均受到限制」且不建议大流量生产使用，社区实测峰值带宽约 **5 Mbps（~625 KB/s）全站共享**，多玩家并发即卡顿；② **免费版不含区域二级缓存**，冷门涂装跨海回源 R2 比例更高；③ 同样无 SLA。 |
| **腾讯云 CDN（商业流量包）** | 连续包月：500 GB **¥80** / 1 TB **¥156**（单次 ¥84 / ¥165，年包 ¥99/¥194）；月免费 **300 万次 HTTPS** | CNAME 接入，大陆需备案 | **原生支持第三方 AWS S3 私有桶鉴权回源**，R2 保持完全私有 | **支持 5 分钟瞬间与天/月累计用量封顶（超限返 404 下线）+ TypeA/B/C/D URL 鉴权（自动忽略鉴权参数不降命中率）** | **触发 EdgeOne 风控后的首选合规切换目标**。全速无上限、有 SLA、R2 原生私有回源配置零折腾，且可直接在 `302` 环节做 10 分钟 URL 鉴权防盗刷。 |
| **多吉云融合 CDN** | **月免 20 GB 流量 + 200 万 HTTPS**；12 个月包：200 GB **¥21** / 1 TB **¥105**（¥0.1025/GB）；HTTPS 超额 ¥0.04/万次 | CNAME 接入，大陆需备案 | 域名源站回源（接 R2 Custom Domain + CF WAF Header 校验） | **支持瞬时/按天/按月封顶限制** + URL 鉴权 + 单链接限速 | **1 TB 以下最便宜的合规商业 CDN**。底层聚合阿里/腾讯/华为节点，单 TB 仅 ¥105 有效期 1 年不怕月度波动浪费。 |
| **阿里云 CDN（商业流量包）** | 活动包约：500 GB **¥57/月**（年包 ¥66.5）/ 1 TB **¥108/月**（年包 ¥117）；月免费 **500 万次 HTTPS**（超额 ¥0.05/万次） | CNAME 接入，大陆需备案 | 传统 CDN 需填域名源站（R2 Custom Domain + 自定义回源 Header 配合 CF WAF 放行） | **免费用量封顶自动下线**（生效约有延迟）+ URL 鉴权 | **500 万免费 HTTPS 请求最优**。单包极便宜但无原厂 S3 私有桶签名界面，需靠 R2 Custom Domain + Header 隔离防止源站暴露。 |
| **阿里云 ESA 基础版 / EdgeOne 个人·基础版** | ESA 基础版 **¥9.9/月**含 50 GB（超量 **¥0.198/GB**）；EdgeOne 个人版 ¥29.9/月含 50 GB / 基础版 ¥399/月含 500 GB | CNAME 接入 | 支持 S3 兼容私有回源 | 含用量封顶、防刷拦截流量不计费（ESA） | **大流量纯分发性价比低于 CDN 流量包**。ESA 基础版跑 500 GB ≈ ¥99/月（高于阿里云 CDN ¥57/月），跑 1 TB ≈ ¥203/月。 |
| **Cloudflare R2 + CF CDN / AWS CloudFront / 七牛** | CF CDN $0 流量（R2 属 Developer Platform 合规）；CloudFront 永久免费 1 TB/月 | CF 无需备案但无内地节点；CloudFront 免费额度不含中国内地 PoP | R2 Custom Domain（原生同网） | CF WAF / Turnstile | **不作国内主力**。国内晚高峰跨境丢包明显；仅适合后续做海外用户分流。七牛免费无 HTTPS 且 1 TB 包近 ¥200，淘汰。 |

---

### 1.4 月度总成本全景对比（基准：20 GB 存储、90% 边缘命中率、150–350 万 HTTPS 请求）`[V]`

> 口径说明：人民币/美元按 ~`7.25` 近似换算；Cloudflare R2 前 10 GB 存储、100 万次写、1000 万次读及全量 Egress 均在永久免费额度内（20 GB 存储月账单稳定仅多出 `10 × $0.015 = $0.15 ≈ ¥1.1`）。

| 方案组合 | 源站存储 + 回源费 | 300 GB / 月 | 500 GB / 月 | 1 TB / 月 | HTTPS 超额敏感度 | 合规性 / SLA / 防刷评估 |
|---|---|---:|---:|---:|---|---|
| **现状：直连阿里云 OSS** | 存储 ~¥2.4 + 0 回源 | **~¥123**（按均价 ¥0.40/GB） | **~¥203** | **~¥403** | 请求 ¥0.01/万次（~¥2–4） | 极稳，但忙时 ¥0.50/GB 成本不可承受 |
| **方案 A（当前推荐）：R2 + EdgeOne 免费版** | 存储 ~¥1.1 + **回源 ¥0** | **~¥1.1** | **~¥1.1** | **~¥1.1** | 0 元不限量 | 国内快、绝无天价账单；**ToS 禁止高比例图片、无 SLA，需冷备域名兜底** |
| **方案 B：R2 + ESA 免费版** | 存储 ~¥1.1 + **回源 ¥0** | **~¥1.1** | **~¥1.1** | **~¥1.1** | 0 元不计费 | 约 **5 Mbps 限速**且无区域二级缓存，并发下载体验差，仅作冷备 |
| **方案 C1（合规低价）：R2 + 阿里云 CDN 流量包** | 存储 ~¥1.1 + **回源 ¥0** | **~¥35–¥58**（100GB包叠加或500GB月包¥57） | **~¥58**（500 GB 月包 ¥57） | **~¥109**（1 TB 月包 ¥108） | **月免 500 万次**（350 万次内 ¥0，超额 ¥0.05/万次） | **完全合规、全速有 SLA**；支持用量封顶；回源需配 Custom Domain + Header 隔离 |
| **方案 C2（零浪费长效）：R2 + 多吉云融合 CDN** | 存储 ~¥1.1 + **回源 ¥0** | **~¥32**（1 TB 年包均摊 + 月免 20 GB） | **~¥53**（1 TB 年包均摊） | **~¥106**（1 TB 12个月包 ¥105） | 月免 200 万次（350 万次超 150 万次 **+¥6**） | **完全合规、包年不过期浪费**；支持瞬时/按天/月封顶；需 R2 Custom Domain 隔离 |
| **方案 C3（最省心 S3 私有）：R2 + 腾讯云 CDN** | 存储 ~¥1.1 + **回源 ¥0** | **~¥50**（100 GB×3） | **~¥81**（500 GB 连订 ¥80） | **~¥157**（1 TB 连订 ¥156） | 月免 300 万次（350 万次超额极少） | **原生支持 S3 私有桶鉴权回源 + TypeA 不降命中率鉴权 + 404 用量封顶** |
| **方案 D：阿里云 OSS + 阿里云 CDN** | 存储 ~¥2.4 + **10% 回源 ¥4.5–¥15** | **~¥63**（含 30 GB 回源 ¥4.5） | **~¥66**（含 50 GB 回源 ¥7.5） | **~¥126**（含 100 GB 回源 ¥15） | 同 C1（500 万次内 ¥0） | 若遭 `?rand=` 缓存穿透攻击，**OSS 回源费 ¥0.15/GB 与 CDN 下行费双重爆表** |
| **方案 E：R2 + 阿里云 ESA 基础版** | 存储 ~¥1.1 + **回源 ¥0** | **~¥61** | **~¥100** | **~¥204** | **HTTPS/WAF 请求不计费** | 含反爬 WAF 拦截流量不计费，但大流量每 GB ¥0.198 贵于传统 CDN |

---

### 1.5 防盗刷与抗账单炸弹三道保险 `[V]`

1. **免费版防穿透（防触发 EdgeOne 风控 / 打穿 R2 B 类免费额）**：
   - 在 EdgeOne 规则引擎对 `liveries/*` 强制配置 **自定义 Cache Key：忽略全部查询字符串（Ignore All Query Strings）**，使 `?t=xxx` 恶意随机参数攻击 100% 命中边缘缓存，绝不穿透回源到 R2。
   - 节点缓存 TTL 强制覆盖 `30–365 天`；限制仅放行 `GET` / `HEAD` 方法；配置单 IP 高频访问限流规则。
2. **切付费 CDN 后的“硬封顶 + 零副作用 Type-A URL 鉴权”**：
   - **硬封顶兜底**：开启 5 分钟瞬间流量/带宽封顶 + 自然天/月累计流量封顶，阈值外动作设为**直接下线返 404（永不自动解封）**，从机制上封死异常账单上限。
   - **`.aliv` 接口免费拿“登录态鉴权保护”**：`MobileLiveryBlobGet`（`/v1/liveries/blobs/:item_id/:version`）本身就是**需要 JWT 登录才能访问的 `302` 接口**！若后续切到腾讯云 CDN / 阿里云 CDN / 多吉云，只需在 `302` 签发目标时拼上 **10 分钟有效期的 Type-A URL 鉴权签名**（`?sign=timestamp-rand-uid-md5hash`）。根据腾讯云 CDN 文档，**开启 Type-A 后边缘节点自动忽略鉴权参数作为缓存键，既不会降低 1% 缓存命中率，又让所有 `.aliv` 链接 10 分钟作废、彻底无法被爬虫/外链盗刷**；同时因客户端以 `(blob_sha256, blob_size)` 复用本地密文，短期签名的 URL 变化对客户端缓存毫无副作用。
   - **预览图保持稳定 URL + IP 限频**：`cover_url` / `preview_url` 必须维持无时间参数的稳定 URL（否则客户端 `sha256(rawUrl)` 会失效重下），依靠忽略 Query 缓存 + 单 IP 限频 + User-Agent 规则防护。

---

## 2. 依据（研究来源与代码核验）

### 2.1 官方一手文档与公开定价依据 `[V]`

| 对象 | 关键核验事实 | 一手出处 |
|---|---|---|
| **Cloudflare R2** | 免费 10 GB-month、100 万 Class A、1000 万 Class B、Egress `$0/GB`；超额存储 `$0.015/GB-month`、Class B `$0.36/百万`；Location Hint `apac` 仅首次建桶有效；`r2.dev` 限非生产测试用，生产用 Custom Domain 或 S3 API。 | [R2 Pricing](https://developers.cloudflare.com/r2/pricing) · [Data location](https://developers.cloudflare.com/r2/reference/data-location) · [Limits](https://developers.cloudflare.com/r2/platform/limits) · [Public buckets](https://developers.cloudflare.com/r2/buckets/public-buckets) |
| **腾讯云 EdgeOne 免费版** | 0 元长期有效，安全加速流量/请求不限量、无超额付费、不承诺 SLA；条款第 2–3 条禁「高比例图片、音视频、游戏安装包」；第 5 条账号欠费将连带隔离；支持 CNAME 与 **S3 兼容 AWS SigV4 私有桶回源**；不支持用量封顶策略；社区实测 >10 MiB 限 ~500 KB/s。 | [EO 免费版说明 (118985)](https://cloud.tencent.com/document/product/1552/118985) · [套餐对比 (94165)](https://cloud.tencent.com/document/product/1552/94165) · [S3 对象存储回源 (122800)](https://cloud.tencent.com/document/product/1552/122800) · [用量封顶 (101093)](https://cloud.tencent.com/document/product/1552/101093) · [社区实测 (linux.do 884633)](https://linux.do/t/topic/884633) |
| **阿里云 ESA 免费版 / 基础版** | 国内站免费版 0 元不计流量/请求，每 UID 限 1 个，峰值带宽与单请求速率受限（社区实测约 5 Mbps），无区域二级缓存，不支持子域名独立站点；国际站 Entrance 版发帖解锁内地加速；基础版 ¥9.9/月含 50 GB（超量 ¥0.198/GB，HTTPS/拦截流量不计费）。 | [ESA 免费套餐](https://help.aliyun.com/zh/edge-security-acceleration/esa/product-overview/free-plan) · [套餐选型对比](https://help.aliyun.com/zh/edge-security-acceleration/esa/product-overview/package-function-comparison) · [回源规则](https://help.aliyun.com/zh/edge-security-acceleration/esa/user-guide/back-to-source-rule-overview) · [基础套餐费用](https://help.aliyun.com/zh/edge-security-acceleration/esa/product-overview/basic-package-fee) · [Entrance 活动](https://www.alibabacloud.com/help/zh/edge-security-acceleration/esa/product-overview/how-to-get-esa-for-free) |
| **阿里云 OSS / CDN** | OSS 外网流出参考价 ¥0.50/GB，CDN 回源流出 **¥0.15/GB**（仅境外同域免），GET ¥0.01/万次；CDN 按量内地 ¥0.24/GB，促销包参考 500 GB ¥57/月、1 TB ¥108/月；静态 HTTPS 前 500 万次免费、超额 ¥0.05/万次；支持用量封顶下线。 | [OSS 计费案例](https://help.aliyun.com/zh/oss/billing-examples) · [CDN 加速 OSS 计费](https://help.aliyun.com/zh/cdn/product-overview/billing-of-oss-content-acceleration) · [CDN HTTPS 计费](https://help.aliyun.com/zh/cdn/product-overview/billing-of-https-requests-for-static-content) · [CDN 基础计费](https://help.aliyun.com/en/cdn/product-overview/billing-rules-of-basic-services) |
| **腾讯云 COS / CDN** | COS 回源 EdgeOne/CDN 收 **¥0.15/GB**（内地）；CDN 连续包月 500 GB ¥80、1 TB ¥156；支持第三方 AWS S3 私有桶鉴权回源、用量封顶（超限 404 下线）与 TypeA URL 鉴权（自动忽略鉴权参数保持命中率）。 | [COS 流量费用 (53863)](https://cloud.tencent.com/document/product/436/53863) · [CDN 流量包 (60462)](https://cloud.tencent.com/document/product/228/60462) · [CDN 源站配置 (41334)](https://cloud.tencent.com/document/product/228/41334) · [CDN TypeA 鉴权 (41623)](https://cloud.tencent.com/document/product/228/41623) |
| **多吉云 / 缤纷云 / 其他** | 多吉云实名免 20 GB 流量 + 200 万 HTTPS 请求，12 个月 1 TB 包 ¥105、超额 HTTPS ¥0.04/万次，云存储 0–10 GB 免费且回源免流；缤纷云免费请求仅 10 万次/月（超额 ¥0.035/万次）；CloudFront 免费 1 TB 排除中国内地；七牛免费不含 HTTPS 且包贵。 | [多吉云价格](https://www.dogecloud.com/price) · [多吉云 CDN 计费](https://docs.dogecloud.com/cdn/manual-billing) · [缤纷云定价](https://www.bitiful.com/pricing) · [缤纷云限制](https://docs.bitiful.com/bitiful-s4/limits) · [CloudFront FAQs](https://aws.amazon.com/cloudfront/faqs) · [七牛 CDN 价格](https://www.qiniu.com/prices/qcdn) |

### 2.2 仓库源码实证与现网 3 个隐藏工程发现 `[V]`

逐行核验主仓与姐妹仓源码，发现若直接切 R2 会踩到以下 **3 个现有代码耦合点**：

1. **服务端配置拆分（`service/r2.go` 与 `service/oss.go` 解耦）**：
   - `service/oss.go` 与 `service/doc_storage.go` 专注头像与文档，`configs.livery_*` 独立控制涂装 R2 与 CDN 域，确保切域名零波及头像/文档；同时提取 `newPooledStorageHTTPClient` 为 OSS 与 Garage 复用连接池，`garageHTTPClient` / `garageStreamHTTPClient` 显式设 `Proxy = nil` 防内网请求被容器代理劫持。
2. **涂装发布本地热备需要受硬盘配额约束（`service/livery_storage.go` & `service/livery_publish_sync.go`）**：
   - 涂装达到 20–30 GB 时不可无上限双写本地 Garage；最终定案：**仅在 R2 写成功后顺带保留受 `DefaultMaxHotGarageMirrorBytes = 3 GiB` 自动裁剪上限约束的热备镜像**，且仅在客户端触发 `?proxy=1` 紧急兜底时使用。
3. **VPS 容器全局 `HTTPS_PROXY` 不得劫持默认 R2 直连传输（`service/r2.go`）**：
   - 宿主机 `app` 容器通过 `HTTPS_PROXY` 走宿主机代理访问 Telegram。`r2DirectHTTPClient`（连接池 `96/48`）与代理开关 `livery_r2_use_proxy` 完全隔离于全局 `http.ProxyFromEnvironment`，避免默认把 R2 寫流量灌入代理并实测支持广州直连 `16` 并发 R2 PUT（~`8.2 MiB/s`）。
4. **数据库 `CHECK` 约束锁死了后端枚举（`migrations/0018_liveries.sql:L34, L68`）**：
   - `livery_packs.cover_backend` 与 `livery_items.storage_backend` 均带 `CHECK (... IN ('oss', 'garage'))`；通过 `migrations/0025_livery_r2_backend.sql` 扩展为 `('oss', 'garage', 'r2')`。
5. **客户端防误回源与增量并发架构（`ala-mobile-tool` `LiveryClient.kt` & `LiveryUploadScreen.kt`）**：
   - `LiveryClient.kt` 带 `PREVIEW_DISK_MAX_BYTES = 100 MiB`、`.followRedirects(true)`、预览图以 `sha256String(rawUrl)` 为键、`downloadPackToLocalWithOutcome` 按 `(expectedSha, expectedSize)` 本地复用及 `MAX_PARALLEL_BLOB_DOWNLOADS = 6` 并发；
   - 预览加载失败走 `downloadPreviewWithFallback` 附 `?proxy=1`、`LiveryUploadScreen` 前置 `Semaphore(5)` 并发上传与 `inFlightUploadJobs.joinAll()`、元数据签名前置去重跳过冗余 PG 往返。

---

## 3. 实现（固化落地蓝图）

### 3.1 基础设施与双域名热切拓扑 `[V]`

```mermaid
flowchart LR
    Client["Android 模块 LiveryClient (6 并发 + 5s 兜底)"]
    API["广州 VPS paddock-api (paddock.takotsubo.cloud)"]
    OSS["阿里云 OSS (仅保留头像与文档)"]
    R2["Cloudflare R2 私有桶 (APAC, Egress 0 元)"]
    EO["主分发: livery.takotsubo.cloud (EdgeOne 免费版 CNAME + SigV4)"]
    BAK["冷备分发: livery-bak.takotsubo.cloud (腾讯CDN / 多吉云 / ESA)"]

    Client -->|"1. 暂存直传 / 详情 JSON / ?proxy=1 紧急热备兜底"| API
    API -->|"CDN preview_url & 302 跳转 / 签名 cdn_url (零主下载流量走 VPS)"| Client
    Client -->|"2. 下载封面与 .aliv (6 并发主力直连)"| EO
    Client -.->|"热切备用 (管理台改配置 5 秒生效)"| BAK
    EO -->|"AWS SigV4 私有回源 (未命中时)"| R2
    BAK -.->|"私有回源或 Custom Domain 回源"| R2
    API -->|"审批 16 并发 Fail-Closed 写 R2 + 同步重叠预热 Core Shield VIP"| R2
    API -.->|"CloseAndWait 先命中共享上层后再开放库可见"| EO
    API -->|"头像与文档读写不变"| OSS
```

- **域名规划（DNS 设短 TTL `60s`）**：
  - `livery.takotsubo.cloud` → CNAME 至腾讯云 EdgeOne 免费版接入地址；
  - `livery-bak.takotsubo.cloud` → 预配备用 CDN（平时 0 流量 0 费用，证书与回源提前调试就绪）。
- **R2 Token 最小权限隔离**：
  - 给 `paddock-api` 建专用 Token（仅目标涂装桶 **Object Read & Write**）；
  - 给 EdgeOne / 腾讯云 CDN 建独立 Token（仅目标涂装桶 **Object Read Only**）；绝不复用全账号管理员 Token。

### 3.2 已定案工程设计细则与服务端改造清单 `[V]`

经 10 轮设计树对齐，以下细则已锁定为实现合同：

1. **数据库迁移（`migrations/0025_livery_r2_backend.sql`）**：
   - 将 `livery_packs.cover_backend` 与 `livery_items.storage_backend` 的 `CHECK` 约束扩展为 `IN ('oss', 'garage', 'r2')`。
2. **独立 R2 客户端（新建 `service/r2.go`，与未提交的 `service/oss.go` 完全隔离）**：
   - 实现 AWS4-HMAC-SHA256 S3 兼容客户端（path-style `https://<account_id>.r2.cloudflarestorage.com/<bucket>/<key>`，region 固定 `auto`，含 `PutObject` / `GetObject` / `HeadObject` / `DeleteObject`）；
   - 使用独立 `http.Transport`（**热切传输模式：`livery_r2_use_proxy` 支持后台在「直连绕过 `mihomo`」与「经容器代理」间免重启切换，默认直连**）+ **3 次幂等指数退避重试**；
   - **全链路一键自检**：测试按钮不仅校验 R2 读写删，而且**对比直连 vs 容器代理两种通路的 RTT**，若已填 `livery_public_base`（或 `livery_blob_public_base`）则写入临时探针对象并从服务端发起真实公网 HTTP 请求校验 EdgeOne / 备用 CDN 回源穿透状态。
3. **涂装暂存 vs 异步 `publishing` 全网 25-VIP 预热流水线（`service/livery_storage.go` & `service/cdn_warmup.go` & `service/livery_crypto.go` & `controller/mobile_liveries.go`）**：
   - **暂存留本地 Garage、审核零跨洋**：开启 `r2` 模式后，投稿草稿与审核图（`liveries/staging/...`）留存 VPS 本地 Garage（国内上传与审核试用 0 跨洋 RTT）；`service/livery_crypto.go` 通过 `liveryImageSem`（`2..4` worker 并发上限）约束 PNG/证明截图解码重压峰值内存，避免突发并发上传打爆小内存 VPS。
   - **审批转 `publishing` 异步态 + `NationwidePublishWarmSession` 全网预热闸门**：点击通过后提交进入 `'publishing'`（「审核通过，正在缓存」，对市场隐藏、`uq_livery_submissions_one_active_update_per_pack` 仍占位），后台以 `16` 并发 Fail-Closed 写 R2 并流式驱动 `NationwidePublishWarmSession`：
     - **Stage 1 健康种子预热 + 故障转移**（`bootstrapMu` + `preferredSeedOrder`）：先选 1 个健康 VIP 点亮 EdgeOne 共享上层 L2 护盾，若首 VIP 失败自动切至下一健康 VIP，杜绝多地域并发冷回源惊群；
     - **Stage 2 封面/预览优先队列全网扫温**：封面与 `256×256` 预览入 `fanoutHigh`、`.aliv` 入 `fanoutLow`，以全局节流 `warmupPacingInterval = 80ms`（约 `12.5 req/s` < EdgeOne `150 req/10s`）与 `warmupPublishWorkers = 10` 推完全部 ~`24–25` 个国内单播三网 VIP；
     - **死节点会话级 3 次熔断**：遇到持续不可达/握手超时的 EdgeOne 异常 VIP（`deadVIPStrikeThreshold = 3`，明确排除 `429` 限流），当场熔断跳过剩余对象与重试轮次，避免 20+ 对象拖死总闸；
     - 全部完成后 `CloseAndWait()` 落 `'approved'` 对外上架；个别残留失败 VIP 再经 `EnqueueLiveryPublishWarmupTargets` 异步补温。
   - **平时常态保活双轨引擎（`2026-12-20` `liveries29` 定案，`service/cdn_warmup.go`）**：
     - **`SelectCoreL2Anchors` 三网 × 跨大区正交精选**：排除 `43.174.*` 海外/公共 Anycast 节点，按 `CT` / `CU` / `CM` 各自覆盖不同大区（`NORTH` / `EAST` / `SOUTH` / `WEST`）选出 `6` 个主力 L2 锚点（裁掉原 `2h` 非核心 VIP `HEAD` 扫盘）。
     - **严禁 `HEAD` / `Range: bytes=0-0`，全程纯完整 `GET` 读至 EOF 并校验 `ContentLength`**：① **启动首轮 + 每 `6h`** `core-full-get` 全量慢扫（取消 `warmupBlobKeepWarmMax=240` 硬上限，全库 `× 6 > 2 GiB` 时自动 `blobCursor` 游标分片轮转）；② **每 `15m`** `core-canary-get` 对每锚点抽检 `8` 条代表对象（`2` 冷预览 + `2` 冷 `.aliv` + `2` 热/新 `.aliv` + `2` 游标轮转 `.aliv`），任意 `MISS` 或 `ttfb >= 600ms` 立即**仅对该锚点**触发全量抢救扫盘（`30m` 冷却防风暴）。
     - **可观测与避让**：`httptrace` 测服务器 TTFB 并拆分 `fast_miss (<450ms)`（国内 L2 接住）与 `slow_miss (>=450ms)`（疑似穿透跨洋回 R2）+ `avg_ttfb`；`ctx.Err()` 或 `done < total` 显式标 `truncated=true` 并报错；遇 `IsPublishWarmupActive()` 或手动预热主动暂停让路。
   - **连接池防自死锁修复（`MobileLiveryPackDownload`）**：`model/db.go` `pgxpool` 上限 `MaxConns = 12`；下载等事务接口严禁在持有 `tx` 未提交期间再调入参为 `*pgxpool.Pool` 的辅助函数（如 `ResolveLiveryURLResolver`），所有 Pool 级读/删统一推迟到 `tx.Commit()` 之后。
   - **`r2` 模式永不将主流量导回 VPS + `3 GiB` 有界应急热备**：已上架对象始终返回 CDN `cdn_url` / 预览直链，本地 Garage 仅保留受 `PruneGarageHotMirrorIfNeeded`（`DefaultMaxHotGarageMirrorBytes = 3 GiB`）自动淘汰约束的热备副本用于客户端 `?proxy=1` 紧急逃生；
   - **配置解耦、分域热切与 Type-A 鉴权（`service/cdn_auth.go`）**：独立 `livery_*` 配置（留空不泄漏 `.r2.cloudflarestorage.com` 私域），支持 `none` / `tencent_type_a` / `aliyun_type_a` / `doge_type_a` 仅签发于 `.aliv` 下载 `302` 与 `cdn_url` 目标。
4. **安全两阶段存量迁移与 Garage 释放（`service/livery_r2_migrate.go`）**：
   - **阶段一（只迁移转正，绝不删源）**：扫描 `backend != 'r2'` 已发布封面与槽位，从 OSS/Garage 读取 → 写入 R2 → **`HeadObject` 验明存在** → 更新单行记录为 `'r2'`（跳过已存在对象，保持幂等）；
   - **阶段二（独立释放本地磁盘）**：确认跑稳后，管理员可通过管理台独立的「确认释放已迁 Garage 副本」按钮批量校验并清理仅存本地 Garage 的旧副本。
5. **管理后台独立页面与客户端并发防卡顿改造（`ala-mobile-tool`）**：
   - 管理台新增 `/system-settings/livery-storage`（「涂装存储与 CDN（R2）」），与头像 [oss.tsx](../../../ala-mobile-paddock/web/src/features/system-settings/oss.tsx) 物理隔离；
   - 客户端同步升级：`LiveryUploadScreen` 前置 `Semaphore(5)` 并发上传 + 提交前 `inFlightUploadJobs.joinAll()`、`RenderPreview256` 单遍渲染、`LiveryClient.kt` `6` 并发下载 `.aliv` 及 `5s / 100 KB/s` CDN 兜底（预览 `4s`）+ `?proxy=1` 异常热备切换，配套 `LiveryOptimizationTest.kt`（`7/7` 通过）。

### 3.3 分阶段演进路线

- **Phase 1（0 元起步期，0–数百 GB/月）**：R2 私有桶 + `livery.takotsubo.cloud` 挂 EdgeOne 免费版；同时把 `livery-bak.takotsubo.cloud` 在**多吉云融合 CDN**（搭配隐藏 R2 Custom Domain + Secret Header 防护，兼容每月 20 GB / 200 万 HTTPS 免费额度拨测）配通待命；后台开放 `livery_public_base` 与 `livery_blob_public_base` 一键切换。
- **Phase 2（遇风控降速或月流量稳破 500 GB+）**：
  - 突发限流时，管理台 5 秒将 `livery_public_base` 切至 `livery-bak.takotsubo.cloud`（完全绕开客户端本地 DNS 缓存与 60s TTL 等待）；随后若长期启用商业 CDN，再把 `livery.takotsubo.cloud` 的 CNAME 正式改指商业 CDN 并切回主域名（让 `256px` 预览图 URL 保持稳定）；
  - R2 内所有已发布文件**原地零迁移**，开启商业 CDN 的「5 分钟瞬间封顶 + 月累计封顶返 404 下线」与 `MobileLiveryBlobGet` `302` Type-A 10 分钟 URL 鉴权，月成本可控在 ¥53–¥157 且 0 爆账单风险。

---

## 4. 已否决的方案（保留记录，不要再试）

- `[X]` **继续直连阿里云 OSS 承接涂装大流量**：忙时 `¥0.50/GB`，500 GB/月超 ¥200，随着涂装库与下载量增长费用线性失控。不要再试。
- `[X]` **使用 `pub-*.r2.dev` 作为国内 CDN 回源地址或直连**：官方明确仅限非生产测试且有限流，国内网络环境 SNI 阻断与丢包严重。不要再试。
- `[X]` **用阿里云 ESA 免费版独挑数百 GB 涂装主下载流量**：实测峰值带宽约 `5 Mbps` 全站共享且缺少区域二级缓存，多用户并发下载即卡死。不要再试。
- `[X]` **无上限把涂装全量长期副本双写广州 VPS 本地 Garage**：数十 GB 涂装会撑爆轻量 VPS 系统盘，因此引入 `DefaultMaxHotGarageMirrorBytes = 3 GiB` 自动淘汰旧副本的上限约束。不要无界双写。
- `[X]` **通过 `MarkCDNKeysWarmingPending` 在预热完成前屏蔽 `cdn_url`、把 `t=0s` 主下载流导回 VPS**（2026-12-06 方案推翻）：轻度并发时看似免回源，但刚上架集中下载会直接把仅 ~54 Mbps 出站的 VPS 干限速；已替换为 `publishing` 全网预热闸门 + 永不抑制 CDN URL。不要再试。
- `[X]` **仅阻塞同步预热 1–2 个 Core Shield VIP、把全网 25 VIP 丢给上架后异步扩温**（2026-12-06 `liveries16` 被 4 张真机实测推翻）：虽已点亮部分共享上层，但过审后等十几秒立刻点开市场仍有 2 套边缘 `MISS` 龟速；已升级为 `publishing` 异步状态推进 `NationwidePublishWarmSession` 全网扫温完毕再切 `'approved'` 对外上架。不要退回单/双 VIP 闸门。
- `[X]` **在持有 `pgxpool` 事务 `tx` 期间调用 `*pgxpool.Pool` 辅助函数**（2026-12-06 并发压测暴露）：`MaxConns = 12` 下 `12` 并发下载全部卡在事务内借第 13 条连接造成 120s 死锁 `500`；已移到 `tx.Commit()` 之后。不要回退。
- `[X]` **把客户端慢速兜底设成过紧的 `3.5s / 200 KB/s`**：实测极少数冷门省市节点未提前扫中时 `MISS` 全程 ~`2.9–3.3s`（~`0.45 MiB/s`），过紧会导致健康的 EdgeOne 回源误切 VPS `?proxy=1`；已放宽至 `5.0s / 100 KB/s`（预览 `4.0s`）。不要设回过紧阈值。
- `[X]` **头像与涂装继续绑定共用 `oss_public_base`**：无法单独对涂装执行 CDN 热切，且会把免费版 CDN 的风控与 SLA 风险传导给全站头像加载。不要再试。
- `[X]` **给 `256×256` 预览图 URL 加上短时有效签名参数**：`LiveryClient.kt:L255` 以 `sha256String(rawUrl)` 作为磁盘缓存文件 key，签名参数变化会导致客户端每 10 分钟 100% 缓存失效重下；短时 URL 鉴权仅适用于 `.aliv` 下载 `302` 目标。不要再试。
- `[X]` **用七牛云 / 又拍云联盟承接数百 GB HTTPS 分发**：七牛免费额度不含 HTTPS 且 1 TB 资源包近 ¥200，又拍云联盟代金券杯水车薪，性价比全面落后 R2 + 阿里/腾讯/多吉云。不要再试。
- `[X]` **用 `HEAD` 或 `Range: bytes=0-0` 刷 L2 或跳过 `HIT` 保活**（2026-12-20 实测证伪）：EdgeOne 官方文档确认存在冷热 LRU 淘汰；实测 `01a24f31-d7ee...aliv` 在 `36.249.95.107` 只发 `HEAD` 后，后续 `GET` 虽报 `EO-Cache-Status: HIT`（`age:59, ttfb=94ms`）却仍以 `513 KB/s` 慢拉 `3.69s`（疑似只缓存头部/首片）。完整对象保活必须发完整 `GET` 读至 EOF。不要再试。
- `[X]` **每 `4h` 暴力全量扫 `23` 个 EdgeOne VIP 保活 `.aliv`**（2026-12-20 核算证伪）：当前 `289.8 MiB × 23 ≈ 6.5 GiB/轮`（`~39 GiB/天 ≈ 1.2 TiB/月`），库扩到 10 GB 即达 `41 TB/月`，极易引爆 EdgeOne 免费版高比例图片风控；改用上线全网预热 + 平时 `6` 个三网跨大区核心锚点双轨保活（流量降 ~74%）。不要再试。
- `[X]` **保活任务写死 `4m/8m` 超时、`warmupBlobKeepWarmMax=240` 硬上限及 `ctx.Err()` 静默返回 `err=nil`**（2026-12-20 线上日志实证）：`8m / 80ms ≈ 6000` 请求，在 `538×23=12374` 队列下 `boot` 被腰斩于 `hit=5926 failed=1` 却假报 `done`（排第 `270/271` 位的预览图与全部 `.aliv` 实际保活率为 `0%`）；已改为动态超时 + 游标分片 + 显式 `truncated=true` 报错。不要再试。

---

## 5. 实测验收与待观察项

- `[V]` **`liveries19` 本地真库全网并发模拟压测（`TestLiveryHighLoadEndToEndNationwideSimulation`，2026-12-06）**：
  - 本地 PG 17 + 真实 TCP Gin + Mock R2 + `25`-VIP EdgeOne 模拟器（含 `1` 慢死节点、429 突发、503 恢复、L2 Shield）：`6` 作者并发传 `6` 套 `32` 图 + `12` 证明、`3` 审核员并发审批，`publishing` 期间市场隐藏；切 `'approved'` 后 `t=0ms` 24 地域客户端与 `12` 并发下载全部一次命中（**`768/768` 预览 `HIT` + `128/128` `.aliv` 下载 `HIT`、`0` 个过审后 R2 回源**，整套端到端压测耗时 `16.67s`）；同期修复了 `MobileLiveryPackDownload` 的 `MaxConns=12` 连接池自死锁。
- `[V]` **`paddock-api:2.0.0-liveries19` 广州 VPS 真实高强上线实测（2026-12-06）**：
  - 真实 `4` 作者并发上传 `12` 槽高分图片至本地 Garage 耗时 `0.91s`；审批转 `publishing` 期间完成 `600/600` EdgeOne 预热探测（`failed = 0`）；上架瞬时从全国 `20` 个国内单播 VIP 直拨探测达到 **`240/240` 预览 `100% HIT`** 与 `125/126` `.aliv HIT`，且确认 `43.174.*` 属于 EdgeOne `NX-CT/Public-114` 海外/公共 Anycast 节点（非单播国内边缘）。压测后库表与 R2 零残留（`users=378`、`packs=6`、`items=19`、`stress_subs=0`）。
- `[V]` **早期 `liveries16` 基准参考**：`16` 并发 R2 PUT `28.0 MiB` `3.401s`（`8.23 MiB/s`）；6 并发下载 8 `.aliv`（`10.40 MiB`）`1.134s`（`9.17 MiB/s`）；显式 `?proxy=1` 从 Garage 读 `1.30 MiB` `0.267s`（服务端 `14.13ms`）。
- `[?]` **EdgeOne 免费版长期运行下 `500 GB+` / 纯图片 `.aliv` 负载风控阈值及 `43.174.*` Anycast 路由稳定性**：依赖线上试跑期间观测 EdgeOne 指标日志与限流情况，若出现限速或封停即刻切至备用域名。
- `[?]` **若冷备选用阿里云 CDN / 多吉云回源 R2 Custom Domain 时的 WAF 兼容性**：依赖接入备域名时在 Cloudflare WAF 配置自定义回源 Secret Header 放行规则并做 `curl` 实测，确认无误拦 403。
- `[V]` **`paddock-api:2.0.0-liveries29` 线上排查与首轮双轨保活实测（2026-12-20）**：
  - 排查取证：全库 `35` 套 / `298` 项（去重 `596` 键，`289.8 MiB`）；最热封面 `age=1150459s`（13.3 天）仍 `HIT`（`69ms`），证实 `max-age=31536000` 生效，失效系 EdgeOne LRU 提前淘汰（`111.51.158.55` `age=372532s`、`36.249.95.107` `age=264535s`）+ 旧保活 `8m` 腰斩（`00:52:25` 日志 `hit=5926/12374`）叠加；`43.174.246/247.116` 即便 `HIT` TTFB 仍 `0.83–1.26s`。
  - 首轮 `boot-core-full-get` 实证（`02:21:26`）：`anchors=6(112.28.174.246,113.240.66.67,123.125.246.68,123.6.40.77,211.136.106.223,211.97.84.91) keys=596 done=3576/3576 hit=2789 miss=787(fast=114,slow=673,avg_ttfb=605ms) warmed=787 failed=0 bytes=1771.9MiB elapsed=6m22s`。
  - 问题对象 6/6 锚点复测：冷预览 `01a24b4c-7278...jpg`（`MISS 1.38–1.52s` → `HIT 66–139ms`，**10–20×**）；冷 `.aliv` `01a24be3-86e4...aliv`（`1.74 MB`，`MISS 3.77–6.83s / 255–462 KB/s` → `HIT 0.178–0.312s / 5.6–9.8 MB/s`，**22–38×**）。
  - 单元与竞态验证：`go vet ./...`、`go test -race -run TestCDNWarmup_CoreL2Anchors ./service/...`（`1.063s`）及全仓 `go test -count=1 ./...` 全绿。
- `[?]` **L2 父池精确去重与华东锚点补充**：`liveries29` 自动选出的 6 锚点中 `123.6.40.77` 与 `123.125.246.68` 偏华北/山东，华东电信主力 `61.170.82.52` 未入前 6；后续依赖 Cloudflare R2 控制台 `GetObject` 计数实测聚类，并持续观察 `core-canary-get` 的 `slow_miss` 与 `rescued=` 指标决定是否微调。
- `[V]` **`paddock-api:2.0.0-cdn-smooth1`（`7422246`）后台冷热分层平滑保活 6.3h 线上实测（2026-12-26 11:43–18:04 CST）**：
  - 方案升级（取代 `l1full1` 重启 6.9 GB 猛扫与每小时 1/4 批脉冲）：① `boot-head-check` 0 字节开机探活并错峰初始化每 VIP LRU 时间戳（仅对真 `MISS`/`l1_cold` 触发定向热集抢救）；② 每 `20m`（`+0–90s` 抖动）全网 0 字节 `all-canary-head` 金丝雀，发现 `MISS` 或缺失 `Age` 的 `L1ColdHIT` 才触发单 VIP 热集完整 `GET` 抢救（60m 冷却，不再因 `SlowHIT` 误报风暴）；③ `vip-hot-get`（全量预览 + 热门/近 72h 更新 `.aliv`，8h 周期）与 `vip-tail-get`（长尾 `.aliv`，16h 周期）按 IP 级 LRU 每次各平滑刷 1 个 VIP，后台独立节流 `380ms`（`~2.6 req/s` / `~6–10 Mbps`）；④ 死 VIP 60m 冷却熔断与北京时间 `03:00–06:59` 夜间静默窗口。
  - 线上实证：`boot-head-check` 22 VIP `66/66 HIT` 仅 `0.0 MiB / 26s`；6.3h 累计拉流 `4.27 GiB`（均速 **`1.54 Mbps`**，`0` 次 `429`、`0` 次 `miss`）；`13:25:13` `113.240.66.67` 连续 3 次失败触发死 VIP 熔断（`failed=3, skipped_dead=1`），同步精准解释同一分钟内用户侧 `27` 个 `.aliv` 回落本地 Garage（`4–27ms` 兜住）；`15:28:18` 捕获 `36.249.95.107` `l1_cold=2` 并定向抢救恢复（`227 MiB / 3m56s, failed=0`）；4 次过审发布全网预热均 `failed=0`；`14:00–18:04` 109 次套装下载仅 `2` 个 `.aliv` 回落 VPS，容器内存 `30.7 MiB`、CPU `0.00%`。
  - 单元验证：`go vet ./... && go test -v -count=1 ./service/...`（含 `service/cdn_warmup_test.go` 5 项新用例）全绿（`11.15s`）。
- `[?]` **`cdn-smooth1` 夜间静默窗口（`03:00–06:59 CST`）线上实证**：`11:43–18:04` 尚未经过凌晨窗口，待次日晨间抽查容器日志确认该时段暂停常规全量轮转、仅保留轻探/按需抢救。
- `[?]` **多吉云国内源站 + 融合 CDN 长期演进对比**：截至 `2026-12-20` 核对 [多吉云价格页](https://www.dogecloud.com/price)，中国境内 12 个月包 `200 GB = ¥21`、`1 TB = ¥105`、HTTPS 1000 万次包 `¥34` 且云存储回源免费；若库容扩到数 GB 或触发免费版风控再切主存储。

---

## 附录：腾讯云 EdgeOne 免费版与多吉云冷备接入 R2 配置清单

1. **R2 侧准备（专用私有涂装桶）**：
   - 新建专用桶（建议命名如 `alamobile-liveries`），Location Hint 选 `apac`（亚太，与华南/新加坡链路最近；注意同一桶名首次创建即锁定区域）。
   - 保持 **Public Access (`r2.dev`) 关闭**。
   - 创建两个独立 Account/Bucket API Token：服务端写入用 `Object Read & Write`；EdgeOne 回源用独立 **`Object Read Only`**。
   - **为多吉云冷备配置隐藏源站域名（仅用于域名回源）**：在 R2 桶 `Settings -> Public access -> Custom Domains` 绑定一个随机隐秘子域（例如 `r2-src-<随机串>.takotsubo.cloud`）；随后在 Cloudflare Dashboard `Security -> WAF -> Custom rules` 建放行保护规则：当 `Hostname equals "r2-src-<随机串>.takotsubo.cloud"` 且请求头 `X-Origin-Auth` **不等于**自定义强随机密钥时执行 **Block**（拦截未经 CDN 的直接穿透访问）。
2. **EdgeOne 免费版侧准备（主力 `livery.takotsubo.cloud`）**：
   - 站点以 **CNAME 模式**接入（只接管子域名 `livery.takotsubo.cloud`）。
   - **源站配置**：类型选 `对象存储源站 > S3 兼容`；回源地址填 `<bucket>.<account_id>.r2.cloudflarestorage.com`（不带 `https://`）；回源协议选 `HTTPS`；开启「私有访问授权」，鉴权版本选 `AWS Signature V4`，Region 填 `auto`，填入只读 Access Key ID & Secret Access Key。
   - **缓存与防刷规则（规则引擎）**：
     - 匹配 `/liveries/previews/*` 与 `/liveries/blobs/*`：节点缓存 TTL 设为 `30 天` 或 `365 天`（遵循不可变文件名）；浏览器缓存 TTL 设为 `30 天`；**自定义 Cache Key 勾选「忽略所有查询参数」**。
     - 安全规则：允许 HTTP 方法仅 `GET`、`HEAD`；按单 IP 设置合理的速率限制阈值（如放行 44 槽正常串行下载，拦截高频脚本爆刷）。
3. **多吉云融合 CDN 侧准备（冷备 `livery-bak.takotsubo.cloud`）**：
   - 添加加速域名 `livery-bak.takotsubo.cloud`（服务区域：中国境内），源站填上一步绑定的隐藏 R2 Custom Domain（HTTPS 回源，回源 Host 同步设为该 Custom Domain）；
   - **回源请求头**：添加 `X-Origin-Auth: <同 Cloudflare WAF 强密钥>`；
   - **防刷与封顶**：配置 `/liveries/` 长缓存、忽略无关参数，并启用封顶保护与（可选）Type-A URL 鉴权（开启后在 Paddock 后台选择 `多吉云融合 CDN Type-A`、填入同一密钥、并开启「忽略鉴权参数回源/缓存」）。
