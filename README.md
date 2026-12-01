# 基于大语言模型Agent的智能商城设计与实现

基于 Spring Boot 3.3.5、MyBatis-Plus 3.5.9、MySQL 8、Redis、RocketMQ、Vue 3 + Vite 5、LangChain4j 0.36.2 + DeepSeek 的智能商城系统，后端运行于 JDK 21（LTS）。

## 当前进度

截至 2026-11-25，基础交易链路与扩展模块已实现，并通过回归验证：`mvn test` 232 例、`npm run build`；接口巡检 `scripts/e2e_check.py` 242 项、`scripts/concurrency_check.py` 8 项于 2026-11-25 在当次构建上重跑通过。

| 域 | 模块 | 状态 | 关键实现 |
| --- | --- | --- | --- |
| 基础 | 认证与三角色权限 | ✅ | JWT + 拦截器；角色以数据库为准，令牌自称 ADMIN 无效；停用账号旧令牌立即失效 |
| 基础 | 商品 / 购物车 / 订单 / 支付 / 售后 | ✅ | 下单 `(user_id, request_no)` 唯一键幂等、库存条件扣减不为负、超时关单与库存回滚 |
| 安全 | 密钥治理与生产配置校验 | ✅ | prod 缺失 `JWT_SECRET` / `PAYMENT_CALLBACK_SECRET` / `MYSQL_PASSWORD` 直接启动失败 |
| 安全 | 支付回调防重放 | ✅ | 签名原文固定字段顺序、时间戳窗口、nonce 一次性、失败原因留痕 |
| 安全 | 敏感字段收敛 | 🟡 | `User` / `Order` 等已走 VO 且 `password` 加 `@JsonIgnore`；商品仍直接返回实体（无敏感字段） |
| 稳定性 | AI 会话并发安全 | ✅ | Redis List 单命令原子追加、会话属主登记（越权 403）、单用户每分钟限流 |
| 稳定性 | Agent 检索下推 SQL | 🟡 | 上下架、库存、预算、关键词已下推；`LIKE` 执行计划与索引命中未核查 |
| 业务 | 收藏与浏览足迹 | ✅ | 收藏唯一键幂等、下架条目保留并标记不可购买；足迹为行为记录的去重投影（90 天 / 100 条），支持单删、清空与个性化开关 |
| 业务 | 优惠券与结算试算 | ✅ | 满减券、限领、试算、下单锁券、支付核销、取消释放、模板删除 |
| 业务 | 交易评价与商家回复 | ✅ | 完成订单 30 天内首评、追评一次、商家回复、口碑只算可见首评、违规隐藏留痕；订单卡片直达「去评价」，卖家工作台带待回复角标 |
| 业务 | 电子发票 | ✅ | 一单一票、金额快照、开具 / 驳回 / 红冲状态机，不含 PDF |
| 业务 | 售后退款流水 | ✅ | 审核通过写 `refund_record`（售后单号唯一键幂等）、换货不计账、退款额统一以流水为口径，售后列表直接展示退款单号；同时回写订单的 `refund_status` / `refunded_amount` |
| 业务 | 经营分析 | ✅ | 商家/平台看板：实收、退款、净收入、已支付订单数、近 7 天走势、商家 TOP 5 商品，全部聚合 SQL |
| 业务 | 退款状态回写 | ✅ | 退款流水写入成功后累加订单已退金额，按应付金额判定 `FULL` / `PARTIAL`；订单列表、详情、管理端订单表都显示退款状态，不再出现"钱退了还显示待发货" |
| 业务 | 物流单号可见 | ✅ | 发货时写承运商与运单号（可指定，缺省生成演示单号），`GET /api/orders/{id}/logistics` 返回真实节点；确认收货置为已签收；商家/管理端订单列表批量回填单号 |
| 业务 | 店铺入驻 | ✅ | `shop` 表一人一条；买家提交申请 → 管理员审核 → 通过时同事务把角色升级为商家；被拒可重新申请并复用原记录；个人中心「我要开店」、工作台「店铺审核」页签 |
| 业务 | 商家身份即时生效 | ✅ | 鉴权每次从库读角色，审核通过后旧令牌立即拥有商家权限，不需要重新登录；个人中心同步本地角色 |
| AI | 评价要点摘要 | ✅ | `GET /api/products/{id}/review-insight`：按好评（4–5 星）/ 差评（1–2 星）分别聚出 TOP3 要点，每个要点带提及条数与原文摘录；固定词表 16 类，最多扫最近 200 条可见首评；同一批评价结果恒定，可复核到原文 |
| 数据 | 列表分页 | ✅ | 我的订单、管理端用户/商品/订单、商家商品/订单全部服务端分页（`page`/`size`，上限 50–100）；订单另提供 `/api/orders/summary` 供页签角标，不再下发全量列表 |
| 数据 | 商品软删除 | ✅ | `product.deleted` 标记，MyBatis-Plus 逻辑删除；删除后商品不再可查，历史订单与经营分析仍能 JOIN 到商品，报表不随删商品丢数据 |
| 业务 | 积分与站内消息 | ✅ | 支付成功发积分（订单号幂等）并写消息；个人中心可查余额、明细、消息并标记已读 |
| 业务 | 操作审计 | ✅ | SHA-256 哈希链 + 管理端链校验，覆盖 5 类关键写操作 |
| AI | 智能导购 Agent | ✅ | 意图识别、工具调用、事实校验、模型不可用时按事实渲染兜底 |
| AI | 事实护栏与可观测 | ✅ | 校验金额（含单价 × 1–50 件的合计）、库存、订单号，并抓「A 商品的价格写到 B 上」；判断类措辞（更适合/保证/性价比最高）不阻断但随响应返回 `unverifiedClaims`；模型答错被拦时返回 `modelRejected=true`（前端提示"已改用规则回答"），日志按 WARN 留痕 |
| AI | 四 Agent 协作导购 | ✅ | 需求理解→商品检索→比较决策→购物车与服务，单段可降级；缺品类只追问一次；每轮返回四段轨迹（含跳过阶段与模型/规则来源） |
| AI | 自然语言搜索 | ✅ | 规则层 + 模型补全 + 白名单校验，前端条件标签可逐项删除 |
| AI | 结构化参数对比 | ✅ | EAV 参数表、按方向判优、并列最优、缺失显示暂无数据 |
| AI | 可信执行与工具轨迹 | ✅ | 每次工具调用留轨迹；写操作两段式确认，token 一次性，重复确认 409 |
| AI | 对话内一键下单 | ✅ | 地址/最优券/金额服务端快照，确认后创建订单并可选演示支付；价格或券变动 409 要求重新确认；模型不可用时规则兜底仍可下单 |
| AI | 平台规则知识库 | ✅ | 20 条规则 + ngram 全文索引；关键词抽取与布尔/OR/LIKE 三级降级；回答带「依据」引用；资料未覆盖时明说未查到；关掉模型仍能返回原文 |

未实现：真实支付渠道与真实物流中转轨迹（都需要商户 / 快递资质，本地环境无法对接）。评价摘要已做，但它是**规则聚类**（固定关键词命中 + 原文摘录），不是模型生成的自由文本。

AI 事实护栏的边界：只校验能被结构化的量（金额、库存、订单号、价格归属），**不校验**商品名、参数、"包邮/7 天无理由"这类承诺；判断类措辞只标注不拦截。`modelRejected` 是运行期信号，没有做持久化统计，需要趋势数据要从日志聚合。进度与取舍见 `IMPROVEMENT_PROMPT.md` 与 `EXTENSION_DESIGN_V2.md` 第 10 节。

## 启动依赖

0. 安装 JDK 21（`JAVA_HOME` 指向 21；`pom.xml` 的 `java.version` 为 21，低于 21 的 JDK 无法编译）。
1. 创建 MySQL 数据库并执行 `sql/schema.sql`、`sql/seed.sql`；已有数据库按顺序执行 `sql/migration-rocketmq-agent.sql`、`sql/migration-payment-callback.sql`、`sql/migration-audit-invoice.sql`、`sql/migration-coupon.sql`、`sql/migration-coupon-delete.sql`、`sql/migration-product-spec.sql`、`sql/migration-review.sql`、`sql/migration-favorite-footprint.sql`、`sql/migration-knowledge.sql`、`sql/migration-refund-record.sql`、`sql/migration-product-soft-delete.sql`、`sql/migration-refund-logistics.sql`、`sql/migration-shop.sql`（均可重复执行），再执行 `sql/seed-knowledge.sql` 导入平台规则（幂等）。
   可选演示数据：`sql/seed-demo-catalog.sql`（补充 10 件商品）、`sql/seed-coupons.sql`（3 张满减券）、`sql/seed-product-spec.sql`（耳机类目的结构化参数）。注意导入时加 `--default-character-set=utf8mb4`，否则中文会写成乱码。
2. 启动 Redis。
3. 后端执行 `mvn spring-boot:run`。
4. 前端进入 `frontend` 后执行 `npm install` 和 `npm run dev`。

默认后端地址为 `http://localhost:8084`，Swagger 地址为 `http://localhost:8084/swagger-ui.html`。

演示账号密码均为 `123456`，正式环境必须替换种子密码和 JWT Secret。

## 端口与环境配置

- 后端默认端口固定为 `8084`（`SERVER_PORT` 可覆盖），与前端 Vite 代理 `frontend/vite.config.ts` 保持一致；数据库名通过 `MYSQL_DATABASE` 覆盖。
- 开发环境使用默认 profile，允许本地演示口令，相关默认值已在 `application.yml` 注释标明"仅限本地演示"。
- 生产环境以 `SPRING_PROFILES_ACTIVE=prod`（或 `--spring.profiles.active=prod`）启动，加载 `application-prod.yml`；该文件不提供任何可用密钥默认值。
- `ProductionConfigGuard` 在 prod profile 下校验 `JWT_SECRET`（非空、非开发默认值、长度 ≥ 32）、`PAYMENT_CALLBACK_SECRET` 与 `MYSQL_PASSWORD`，缺失或不合规时启动直接失败并列出缺失项，不带病启动。
- 接口响应不返回口令哈希：`User.password` 已标注 `@JsonIgnore`，`GET /api/users/me` 返回 `UserView`。


## 三种身份

- 消费者（`BUYER`）：浏览商品、加入购物车、下单支付、确认收货、维护个人资料和地址。
- 商家（`SELLER`）：登录后进入商家工作台，查看商品与经营数据，管理自己的商品并处理已支付订单发货。
- 管理员（`ADMIN`）：登录后进入管理工作台，查看平台统计，管理用户身份与账号状态，审核商品上下架、店铺入驻并查看全部订单。

新注册账号一律是买家。要成为商家有两种方式：在「个人中心 → 我要开店」提交申请，由管理员在工作台「店铺审核」通过；或由管理员直接在用户管理里改角色。审核通过后**不需要重新登录**——鉴权每次从库里读角色，旧令牌立即拥有商家权限。

登录页支持身份选择，后端会校验账号真实角色；管理员与商家接口使用独立的角色权限注解保护。

## 演示账号

`buyer`、`seller`、`admin` 的密码均为 `123456`，分别对应消费者、商家和管理员身份。

## 本次验证

- `npm run build`（`frontend`，含 `vue-tsc` 类型检查；构建产物按路由拆分，首屏 JS 由 1.24 MB 降至约 340 KB）
- `mvn -q -DskipTests compile`
- `mvn test`（232 个用例：意图路由与知识库让位、事实护栏的件数合计与价格归属、评价摘要按星级分离与并列稳定排序、开店申请状态流转与审核升级角色、物流默认单号生成与权限校验、退款回写幂等、订单分页参数收敛与页签汇总、退款流水幂等与换货不计账、经营口径实收减实退且不为负、Agent 多角色分流与追问、支付金额校验、签名、时间戳窗口、nonce 重放与失败归还、重复流水、模拟支付开关、生产配置校验、券限领与状态机、发票状态机、NL 解析、审计哈希链、商品对比对齐与判优、回答事实校验、Agent 草稿确认与重放、价格变动时草稿保留、Agent 下单快照与金额变动复核、鉴权拦截链路、评价资格与商家回复、口碑统计、批量口碑只查一次、知识库检索与降级）
- `python scripts/e2e_check.py`（241 项接口级巡检：鉴权、商品、结构化对比、购物车、券与券删除、下单/幂等、支付回调、履约、交易评价、售后、发票、超时关单、AI 导购、收藏足迹、知识库引用；结束自动清理测试数据）
- `python scripts/concurrency_check.py`（8 项并发巡检：库存不超卖、券不超发、同用户限领不误杀）
- `python scripts/mcp_check.py`（12 项 MCP 巡检：stdio 握手、4 个工具、令牌三种状态、断连退出；需先 `cd mcp-server && mvn package`）
- `python scripts/verify_refund_analytics.py`（14 项真机联调：下单 → 支付 → 积分与消息 → 售后审核 → 退款流水 → 商家/平台经营口径对账；需要后端已启动，会在演示库留下真实订单）
- `MALL_TOKEN=<管理员令牌> python scripts/verify_pagination_soft_delete.py`（30 项真机联调：订单分页与页签计数、管理端三张列表分页、商品软删除后详情 404 与统计口径、售后列表退款单号；不给令牌时只跑买家侧 11 项）
- `MALL_BUYER_TOKEN=... MALL_SELLER_TOKEN=... MALL_ADMIN_TOKEN=... python scripts/verify_refund_logistics.py`（21 项真机联调：建品上架 → 下单支付 → 发货拿单号 → 查物流 → 确认收货转已签收 → 售后审核 → 订单回写已退金额）
- `MALL_ADMIN_TOKEN=... python scripts/verify_shop_apply.py`（21 项真机联调：开店申请 → 重复提交拦截 → 审核前无商家权限 → 审核通过角色升级 → 旧令牌即时生效 → 重复审核拦截 → 被拒后重新申请）
- `MALL_BUYER_TOKEN=... MALL_SELLER_TOKEN=... python scripts/verify_review_insight.py`（19 项真机联调：无评价时返回空摘要 → 两笔订单走完支付/发货/收货 → 5 星与 1 星评价 → 好评与差评分别聚类、摘句来自原文、摘要含统计口径 → 不存在商品 404；脚本自清理商品与订单）

## 退款流水与经营分析

- **退款流水**：售后审核通过时写 `refund_record`（`refund_no` 对外、`after_sale_no` 唯一键保证一单一笔）；换货不涉及资金，不产生流水；重复审核由唯一键兜底，不写第二条。
- **口径统一**：经营分析里的退款额只读退款流水，不再从售后状态反推。平台看板的"成交金额"是实收（已支付订单合计），净收入 = 实收 − 实退，两者分开展示，不再混成一个数字。
- **看板接口**：`GET /api/seller/dashboard`、`GET /api/admin/dashboard` 追加 `analytics` 字段——`paidAmount`/`refundAmount`/`netAmount`/`paidOrders`/`refundCount`/`salesTrend`/`refundTrend`（最近 7 天，服务端补零对齐）/`topProducts`（商家 TOP 5）。
- **实现取向**：计数与金额全部走聚合 SQL（`StatsMapper`），商家看板不再把本店商品与订单整表读进内存。
- 升级数据库执行 `sql/migration-refund-record.sql`。

## 积分与站内消息

- **发放时机**：支付成功时按"消费 10 元得 1 分"发积分（`points_ledger` 按 `order_no` 唯一），同时写一条"已支付"站内消息；下单时写一条"待支付"消息。
- **幂等**：积分靠 `uk_points_order`、消息靠 `uk_notification_order_type`，所以 RocketMQ 开启时消费者也会写，关闭时主流程同步补写，两种模式都不会重复发放。
- **接口**：`GET /api/users/me/points`（余额、累计获得、最近 10 条明细）、`GET /api/notifications?limit=`（列表 + 未读数）、`POST /api/notifications/{id}/read`、`POST /api/notifications/read-all`。
- **页面**：个人中心侧栏显示可用积分，内容区"积分与消息"展示明细与消息列表，可单条或全部标记已读。

## 支付回调签名与防重放

- 回调字段：`orderNo`、`paymentNo`、`amount`、`status`、`timestamp`（秒级 epoch）、`nonce`（随机串，≤ 64 字符）。
- 签名原文固定格式：`v1|orderNo|paymentNo|amount|STATUS|timestamp|nonce`。字段顺序不可调整；首尾空白去除；`status` 统一大写；`amount` 固定两位小数（超过两位直接拒绝）；编码 UTF-8；HMAC-SHA256 后取小写十六进制，放在请求头 `X-Payment-Signature`。
- 校验顺序：签名 → 时间戳窗口（默认 ±300 秒，`PAYMENT_CALLBACK_TOLERANCE_SECONDS` 可调）→ 非 SUCCESS 通知直接返回（不占用 nonce）→ 占用 nonce → 业务处理。
- nonce 只在处理成功时保留：业务失败会归还 nonce，渠道可以用同一报文重投，不会被误判成重放；重复 nonce 返回 409，超窗时间戳返回 401。
- nonce 通过 Redis `SET NX` 原子占用，TTL 为时间窗两倍；Redis 不可用时回调返回 503（失败关闭），不在失去防重放能力时放行。
- 回调结果写入 `payment_record`：成功为 `SUCCESS` 并清空 `fail_reason`；失败为 `FAILED` 并记录 `fail_reason`、`raw_payload`（签名原文快照）、`callback_at`，`callback_count` 累计到达次数。
- 已有数据库升级先执行 `sql/migration-payment-callback.sql`（幂等，可重复执行）。

## Agent 能力

- 导购链路拆成四个职责单一的 Agent：**需求理解**（预算/品类/场景/空间/偏好/数量，缺品类只追问一次）→ **商品检索**（上下架/库存/价格/类目下推 SQL，补评价与打分；关键词未锁定时按场景/空间收敛）→ **比较决策**（同品类对比、结构化参数含最优项与单位、推荐理由与取舍，模型关闭时规格差异仍进理由）→ **购物车与服务**（搭配清单、加购/下单草稿、订单与售后）。
- 检索与打分是确定性代码，模型只负责"理解"和"表达"；比较 Agent 的文案必须通过 `AnswerFactGuard`，失败退模板。
- 每轮响应返回 `stages` 四段轨迹（含耗时、RULE/MODEL/FALLBACK 来源、是否跳过），前端在 AI 面板直接展示"这次谁参与了"。
- 任一阶段异常整体退回单 Agent 兜底；模型不可用时四段链路仍能完整跑通（实测见 `AGENT_COLLAB_DESIGN.md`）。
- 远程 Agent 使用 LangChain4j `AiServices` 和 `@Tool` 接入 DeepSeek，提供商品检索、查看购物车、加购、下单和订单查询工具；工具实例绑定当前登录用户，订单查询由后端按用户归属过滤，模型不能传入或修改 `userId`。
- 对话按用户和 `conversationId` 存入 Redis，保留最近 6 轮；下单意图仍能由规则兜底生成草稿。
- 生产环境默认关闭远程 AI，必须通过 `AI_ENABLED=true` 与环境变量注入密钥；支付回调必须配置 `PAYMENT_CALLBACK_SECRET` 并使用 HMAC-SHA256 签名。
- 详细验收场景见 `TESTING.md`，多 Agent 编排细节见 `AGENT_COLLAB_DESIGN.md`。

## AI 一键下单

- 对话里说“把降噪耳机下单”“结算购物车”，Agent 调 `prepareCheckout` / `prepareCartCheckout` 生成订单草稿：服务端取默认地址、自动挑优惠最大的可用券、快照单价与应付。
- 前端展示订单确认卡（商品行、收货人、地址、优惠、应付），用户点「确认下单」或「下单并支付」后才会真正创建订单；`payNow` 只对本次确认生效。
- 草稿存 Redis 10 分钟、一次性消费，重复确认返回 409；确认时重新核对库存、价格与券，金额与草稿不一致直接 409，避免“看到 299 元、按 329 元扣款”。
- 加购仍走原 `/api/ai/actions/{token}/confirm`，下单走 `/api/ai/orders/{token}/confirm`，两套闸门都要求前端确认，MCP 外部进程仍不暴露任何写操作。
- 设计细节、校验清单与验收用例见 `AGENT_CHECKOUT_DESIGN.md`。

## MCP 接入（外部客户端）

站内 Agent 的工具调用与外部客户端的 MCP 调用共用同一套业务接口——能力只有一份，出口有两个。

- 位置：`mcp-server/`（独立 module，`mvn package` 产出 `target/mall-mcp-server.jar`，约 6 MB）
- 传输：stdio，由客户端拉起进程，不占端口、不加鉴权面
- 工具：`search_products`、`compare_products`、`get_product_detail`、`list_my_orders`（只有最后一个需要 `MALL_TOKEN`）
- **不暴露写操作**：站内「草稿 → 前端确认卡片 → 落库」的两段式闸门在外部客户端不存在，放开等于让模型替用户下单
- 安全边界：令牌原样转发给 `AuthInterceptor`，能看到的与商城登录用户完全一致，无权限提升

客户端配置示例、排障说明见 `mcp-server/README.md`；离线验证用 `python scripts/mcp_check.py`。

## RocketMQ 事务消息

- 开启 `ROCKETMQ_ENABLED=true` 后，订单创建通过 RocketMQ 事务消息执行；订单写入、订单明细写入和库存条件扣减位于同一个 Spring 本地事务中，消息只在本地事务提交后对消费者可见。
- 订单使用 `requestNo` 作为业务幂等键，数据库唯一索引为 `(user_id, request_no)`；库存扣减使用库存下限和 `version` 乐观锁条件，前端重试复用同一请求号。
- `ORDER_CREATED` 消息由积分和通知两个独立消费组处理；消费落库使用 `INSERT IGNORE` 或唯一键防重复，异常通过抛出运行时异常触发 RocketMQ 重试。物流不再在下单时占位，改为发货时由 `LogisticsService` 写入真实单号。
- `OrderEventCompensationService` 定期重发最近订单事件，弥补消费者暂时不可用或消息处理失败的场景；开启前执行 `sql/migration-rocketmq-agent.sql`，并规划死信队列和告警。


## 购买与 AI 导购

- 首次初始化数据库时执行 `sql/seed.sql`，脚本会创建演示商品和买家默认地址；已有数据库需重新执行新增的商品与地址语句。
- AI 导购优先调用 OpenAI 兼容接口；配置 `DEEPSEEK_API_KEY` 后即可启用，未配置密钥时自动使用商品库本地推荐，不再返回占位文本。
- 可通过 `AI_ENABLED=false` 强制关闭远程模型调用。
- 卖家登录后可在工作台新增、编辑商品信息，并对自己名下的商品执行上架和下架操作。
- 首页商品卡片进入商品详情页；卖家可从自己的商品列表进入详情编辑页，修改商品资料并管理上架状态。

## 优惠券（店铺满减券）

首期只做店铺满减券，不做红包、跨店平台券与叠加。

- **发券**：商家在工作台「优惠券」页签配置名称、门槛、优惠额、总量、每人限领与有效期；`POST /api/seller/coupons`，`PUT /api/seller/coupons/{id}/status` 可停用/启用，`DELETE /api/seller/coupons/{id}` 可删除。
  停用会立刻让已领的券无法使用；删除只停止对外发放——无人领取时物理删除，已有人领取时软删除隐藏，已发出去的券仍可用到有效期结束。
- **领券**：`GET /api/coupons` 领券中心、`POST /api/coupons/{id}/claim` 领取、`GET /api/coupons/mine?status=` 我的券。领取用"条件更新占位 + 唯一键 `(coupon_id,user_id,claim_seq)`"防超发与重复提交，每人限领张数按已领取数量校验。
- **试算**：`GET /api/orders/preview/from-cart?userCouponId=` 由服务端按商品价格快照计算原价、优惠与应付，并返回每张券"可用/不可用原因"（如"还差 ¥100.00 可用"）。**前端不参与金额计算，也不能提交最终金额**。
- **下单锁券**：`POST /api/orders/from-cart` 带 `userCouponId`，券的归属、状态、有效期、门槛在扣库存前复核，再用条件更新把券从 `AVAILABLE` 置为 `LOCKED`，同一张券并发下单只允许一笔成功（失败方整单回滚，库存一并撤回）。
- **状态流转**：`AVAILABLE →(下单) LOCKED →(支付成功) USED`；未支付取消或超时关单时 `LOCKED → AVAILABLE`，若此时已过有效期则转 `EXPIRED`；已支付订单退款**不自动返券**。
- **金额口径**：`应付 = 商品原价 − 券优惠`（首期运费 0），订单表分别保存 `original_amount`、`discount_amount`、`total_amount` 与券名快照，支付回调按 `total_amount` 校验金额；优惠额最多抵扣到应付 0.01 元，不允许零元订单。
- **页面**：`/coupons` 领券中心与我的券；购物车结算弹窗内选券，默认自动选中优惠最大的一张，可切换或取消。

## 自然语言搜索（NL2Filter）

`POST /api/products/nl-search`，请求 `{ "query": "500以内的降噪耳机，销量高的", "page": 1, "size": 12 }`。未登录可用。

- **规则层先行**：正则与词典抽取价格（`500以内` / `300-800` / `千元内` / `一千五以内`）、排序（销量/便宜/最新）、类目口语词、品牌；剩下的残句作为关键词。
- **模型只补空缺**：配置 `DEEPSEEK_API_KEY` 后，未识别的字段交给模型补齐，要求严格 JSON、温度 0、超时 `NL_SEARCH_TIMEOUT_MS`（默认 800ms）；超时或 JSON 非法直接丢弃模型结果。
- **白名单校验**：字段名固定、类目必须是叶子类目、品牌必须在在售品牌集合内（否则降级为关键词）、价格区间 `0 ≤ min < max ≤ 100000`、排序只能是 `price_asc/price_desc/sales/default`。解析结果只能拼成普通查询对象，**不存在拼接 SQL 的路径**。
- **降级与缓存**：无 Key / 超时 / 解析失败 → 规则结果；规则也没识别出结构化条件 → 退化为关键词搜索。响应 `source` 如实返回 `LLM` / `RULE` / `FALLBACK`。同一句解析结果在 Redis 缓存 `NL_SEARCH_CACHE_MINUTES`（默认 10 分钟）。
- **前端交互**：搜索框输入长句或带预算/排序意图的内容时自动走解析（短词仍走普通搜索）；解析结果以可逐项删除的标签呈现，删除标签改走普通分页接口，不再调用模型。

演示商品补充脚本 `sql/seed-demo-catalog.sql`（固定主键 101-110，`INSERT IGNORE` 幂等）：原始种子只有 6 件商品，加上后价格与销量分布足够体现条件差异，回滚语句写在脚本头部注释里。

## Redis 实现

- 商品详情使用 Cache-Aside：缓存命中直接返回，未命中通过 Redis 互斥锁重建；不存在或已下架商品会缓存空值 60 秒，正常详情缓存 10–15 分钟。
- 商品 ID 使用 Redis Bitmap 布隆过滤器拦截明显不存在的请求，启动预热时重建过滤器，新增商品自动写入；Redis 有故障时自动放行并回源数据库。
- 详情访问量记录在 Redis ZSet 热点排行榜，热点商品使用更长且带随机抖动的 TTL（30–45 分钟），降低热点 key 同时失效造成的雪崩风险。
- 商品新增、编辑、上下架、删除、下单扣库存、取消订单回库存和管理员审核都会主动删除对应详情缓存。
- 应用启动后默认预热所有已上架商品详情，可通过 `PRODUCT_CACHE_WARM_UP=false` 关闭。
- JWT 登出会将当前令牌摘要写入 Redis 黑名单，过期时间与令牌剩余有效期一致；Redis 不可用时商品请求回源数据库，认证请求返回 503。

Redis 默认连接 `localhost:6379`，可通过 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` 和 `REDIS_DATABASE` 覆盖。
"# demo2" 
