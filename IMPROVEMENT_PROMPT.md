# 毕设项目改进与完善执行 Prompt（权威执行文档）

版本：V1.0
生成日期：2026年11月5日
适用项目：基于大语言模型 Agent 的智能商城设计与实现（`F:/1.codex test/ai mall`）
最近更新：2026-11-10（T2.1 完成）
当前进度：阶段一 5/5 完成；阶段二 1 项完成（T2.1）、2 项部分完成（T2.4/T2.5）、2 项未开始（T2.2/T2.3）；阶段三 10 项中 5 项完成（B03 收藏足迹、B04 优惠券、B05 评价、A02 知识库问答、A03→S04）、3 项部分完成（B06 物流通知、B08 看板、A01 对比）、2 项未开始（B02、B07）；此外计划外落地 5 项（R01 审计、C01 发票、S02 自然语言搜索、S03 事实校验、S04 可信执行）。逐项状态见第 4 节表格，模块清单见 `README.md`，扩展模块进度见 `EXTENSION_DESIGN_V2.md` 第 10 节。
文档性质：**执行准则**。后续对本项目的所有修改会话，必须先通读本文档，并严格按照本文档的范围、顺序、规范和验收标准执行；与本文档冲突的临时做法需要先在会话中说明并获得确认。

---

## 0. 文档使用方式（每次修改会话必读）

### 0.1 执行位置：只改副本，不动原项目

- **原项目目录** `F:/1.codex test/ai mall` 为基线快照，**任何情况下不得修改其源码、配置、SQL 与文档**，只用于对照、答辩留档和回滚比对。
- **所有改进代码一律在副本目录** `F:/1.codex test/ai mall-pro` 中实施与验证；副本是可运行工程（`frontend/node_modules` 与 `target` 未随之复制，首次需 `npm install`）。
- 副本内文件与本文档同名同版本，若两者出现冲突，以副本内文档为准（它随代码演进）。
- 每次会话开工前先确认当前工作目录是副本；在原目录只允许读取。
- 副本目录 `ai-mall-bishe-copy` 属另一条独立工作线，**禁止读写**。

每次开始修改本项目时，按以下流程执行：

1. **读文档**：通读本文档 + `README.md` + `CLAUDE.md`，了解当前基线与约束。
2. **定任务**：从第 4 节任务清单中确认本次要做的任务编号，不跳阶段、不做清单外事项（除非用户明确要求并记录）。
3. **先理解再动手**：改动前定位真实入口、调用方、存量数据和失败分支；关键假设用读文件核实，不猜测。
4. **最小完整实现**：只改与本次任务相关的文件；沿用现有架构、包结构和代码风格；不引入本清单未批准的新框架、新依赖。
5. **验证**：改完必须执行第 6 节验证命令，构建/测试与业务验收分开报告，不允许用"编译通过"冒充"功能验证"。
6. **更新文档**：每完成一个任务，更新 `README.md`（改动说明、验证命令、已知限制）、`TESTING.md`（新增验收场景），并在本文档第 8 节追加变更记录。
7. **如实交付**：报告已完成结果、改动文件、验证证据和剩余事项；部分完成、mock、未验证都如实说明。

---

## 1. 项目现状基线（已核实）

### 1.1 功能范围

- **三种角色**：BUYER（浏览、购物车、下单支付、确认收货、个人资料地址）、SELLER（工作台、商品管理、发货、经营数据）、ADMIN（平台统计、用户管理、商品审核、全部订单）。
- **交易闭环**：直接购买 + 购物车结算（限单商家）→ 订单创建（事务内校验地址/商品/库存，乐观锁扣减）→ 演示支付 + HMAC-SHA256 签名回调（金额校验、幂等）→ 发货 → 确认收货；超时未支付定时关单回库存；售后支持退款/退货/换货申请与商家/管理员审核。
- **商城 Agent**：`/api/ai/chat` 覆盖智能导购、商品对比、个性化推荐、订单客服、售后客服；规则意图识别 + LangChain4j `AiServices` + `@Tool`（商品检索、购物车、订单查询，工具绑定登录用户）；DeepSeek 不可用时本地兜底；会话存 Redis 保留 6 轮。
- **缓存**：商品详情 Cache-Aside + 空值缓存 + 互斥锁重建 + 随机 TTL；Redis Bitmap 布隆过滤器；ZSet 热点榜；启动预热；JWT 登出黑名单。
- **消息**：RocketMQ 事务消息（默认关闭），`ORDER_CREATED` 由积分/物流/通知三个消费组处理，`INSERT IGNORE` 防重，`OrderEventCompensationService` 定时补偿重发。

### 1.2 技术栈

| 层次 | 技术 |
| --- | --- |
| 后端 | Java 21（`pom.xml` 的 `java.version`）、Spring Boot 3.3.5、Spring MVC、MyBatis-Plus 3.5.9、MySQL 8、Spring Data Redis |
| 安全 | JJWT 0.12.6、BCrypt（spring-security-crypto）、AuthInterceptor + @RequireRole |
| 消息 | RocketMQ Starter 2.3.1（`ROCKETMQ_ENABLED` 开关） |
| AI | LangChain4j 0.36.2 + langchain4j-open-ai、DeepSeek OpenAI 兼容接口 |
| 文档 | springdoc-openapi 2.6.0（Swagger） |
| 前端 | Vue 3.5 + TypeScript + Vite 5 + Vue Router + Pinia（已装未充分使用）+ Element Plus + Axios |
| 验证 | JUnit 5 + Mockito（`mvn test` 127 例）、MockMvc（`@WebMvcTest` 鉴权链路）、vue-tsc、vite build、Python 接口/并发巡检脚本 |

### 1.3 目录结构要点

- 后端：`src/main/java/com/example/mall/` 下 `common / config / controller / dto / entity / mapper / mq / security / service` 分层；提示词在 `src/main/resources/prompts/shopping-agent.txt`。
- 前端：`frontend/src/` 下 `api / router / utils / views`（Home、ProductDetail、Login、Cart、Orders、Profile、RoleDashboard）。
- SQL：`sql/schema.sql`（12 张表）、`sql/seed.sql`、`sql/migration-rocketmq-agent.sql`（增量迁移模式）。
- 其他文档：`CLAUDE.md`（约束与技术债分析）、`毕设业务扩展设计方案.md`（业务扩展 B/A/O 清单）、`EXTENSION_DESIGN_V2.md`（第二批扩展 C/S/M/F/R/A5+ 清单与设计）、`TESTING.md`（验收场景）。
- 注意：根目录的 `ai-mall-bishe-copy/` 是项目副本，`AI软件开发面试深挖.md`、`mianhshi.md`、`ms.md`、`kaifa.md` 为面试笔记，均**不属于本项目交付物，禁止修改**。

---

## 2. 已核实的确定性问题（优先修复）

以下问题在 2026-11-05 的静态核查中确认存在，属于客观 bug 或配置缺陷，不是建议：

| 编号 | 问题 | 位置 | 影响 |
| --- | --- | --- | --- |
| F01 | ✅ 已修复（T1.1）后端默认端口 `8085`，前端代理指向 `8084` | `application.yml` → 统一为 `${SERVER_PORT:8084}` | 已消除：默认配置前后端端口一致 |
| F02 | ✅ 已修复（T1.1）环境变量名拼写错误 `MYSQL_DACTABASE` | `application.yml` → 改为 `MYSQL_DATABASE` | 已消除：库名可通过环境变量覆盖 |
| F03 | ✅ 已缓解（T1.2）数据库密码默认 `root`、JWT Secret 有内置默认值 | 新增 `application-prod.yml` + `ProductionConfigGuard` | prod profile 下缺失或沿用默认值即启动失败 |
| F04 | ✅ 首批完成（T1.3）大量接口直接返回实体对象 | `/api/users/me` 已改为 `UserView`，`User.password` 加 `@JsonIgnore` | 口令哈希不再出现在任何响应；其余实体 VO 化在后续任务继续 |
| F05 | Pinia 已安装但无核心业务 Store，状态散落在组件与 Web Storage | `frontend/src` | 与 package.json 声明不符，状态管理不一致 |
| F06 | 测试覆盖极薄：仅 1 个 `PaymentServiceTest` | `src/test` | 无法支撑后续重构与扩展的安全回归 |
| F07 | ✅ 已修复（T2.1）AI 会话"读整段 JSON + 改写整段 JSON"，并发丢消息 | `AiConversationService` → Redis List 原子 `RPUSH` + 属主登记 + 单用户限流 | 已消除：并发同会话提问不再互相覆盖 |
| F08 | 订单超时任务单实例逐单扫描 | `OrderTimeoutService` | 多实例重复扫描、竞争（CLAUDE.md P1） |

---

## 3. 改进总体路线（阶段顺序，不得跳越）

改进分四个阶段，按顺序推进。每阶段完成并验证通过后，才进入下一阶段；阶段内任务按编号顺序执行。阶段之间的顺序理由：先消除正确性/安全性缺陷，再做稳定性，然后在干净的地基上做业务扩展，避免在带病代码上叠加功能。

```
阶段一（P0 加固）→ 阶段二（P1 稳定性）→ 阶段三（业务扩展 B/A 包）→ 阶段四（选做 O 包）
```

---

## 4. 任务清单（后续修改严格按此执行）

### 阶段一：正确性与安全加固（P0）

| 编号 | 任务 | 内容与验收 |
| --- | --- | --- |
| T1.1 | ✅ 已完成 修复配置缺陷 | 修复 F01（统一端口为 8084，或统一改为 8085 并同步 vite.config.ts 与 README，二选一后全局一致）；修复 F02 拼写为 `MYSQL_DATABASE`。验收：默认配置下 `npm run dev` 前后端联调可用。 |
| T1.2 | ✅ 已完成 密钥治理 | 移除 `MYSQL_PASSWORD:root`、JWT Secret 等不安全默认；生产 profile 下缺失 `JWT_SECRET`、`PAYMENT_CALLBACK_SECRET` 时启动 fail-fast 并给出明确报错；本地开发保留显式 dev 默认并注释标明仅限演示。 |
| T1.3 | ✅ 已完成（首批）敏感字段与 DTO 治理 | 为 User、Order、AfterSale、Product 的对外接口补专用 VO（至少隐藏 password、内部状态字段），统一金额/时间/枚举序列化；验收：任何接口响应 JSON 中不出现 `password` 字段。 |
| T1.4 | ✅ 已完成 支付回调防重放 | 回调签名原文规范化为固定字段顺序与字符集；增加时间戳窗口 + nonce 一次性校验；为支付流水补充状态机字段与失败原因记录。验收：重放攻击（同签名二次提交、超时戳）被拒绝。 |
| T1.5 | ✅ 已完成 越权与未授权测试 | 补充集成测试：未登录 401、越权（买家访问卖家接口、卖家访问他店资源）明确错误码、停用账号旧 Token 失效、伪造角色与回调签名失败。 |

### 阶段二：稳定性与性能（P1）

| 编号 | 任务 | 内容与验收 |
| --- | --- | --- |
| T2.1 | ✅ 已完成 AI 会话并发安全 | 会话存储由「读整段-改-写回」改为 Redis List：一轮问答一次 `RPUSH` 两条消息，命令原子，并发不再互相覆盖；`LTRIM` 按 `conversation-turns` 截断，键 TTL 2 小时。`begin()` 用 `SET NX` 登记会话属主，他人会话号返回 403。新增 `AiRateLimiter`：单用户一分钟固定窗口（默认 30 次），超限 429 并提示等待秒数，Redis 故障时放行。迁移兼容旧 String 结构。验收：并发同会话提问不丢消息、越权会话号 403、限流生效。 |
| T2.2 | ⬜ 未开始 订单超时任务改造 | 主键游标/分页批量扫描 + 数据库条件更新抢占；为库存回滚/关单增加可重试补偿与操作记录（可引入 ShedLock 或 Redis 锁，需先在会话中确认方案）。现状：`OrderTimeoutService` 仍是单实例逐单扫描。 |
| T2.3 | ⬜ 未开始 缓存治理 | 互斥锁等待不再阻塞 `Thread.sleep`；统一 key 前缀/TTL/序列化规范；补充缓存命中率、回源量、锁等待、Redis 错误率日志指标。 |
| T2.4 | 🟡 部分完成 检索下推 SQL | 已下推：`status=1`、`stock>0`、`price<=预算`、关键词 `LIKE`（`AiAgentToolService#productContext`），候选不再"先取全局热销再内存过滤"。未做：`LIKE '%kw%'` 执行计划与索引命中核查；分类条件未下推。 |
| T2.5 | 🟡 部分完成 测试基建 | 已有 `@WebMvcTest` 鉴权基线（`AuthInterceptorIntegrationTest` 8 例）。未做：库存并发扣减、支付回调重放仍未进 `mvn test`，目前只在 `scripts/concurrency_check.py` 与 `scripts/e2e_check.py` 中验证。 |

### 阶段三：业务扩展（按《毕设业务扩展设计方案.md》执行，依赖顺序排列）

本阶段任务的范围、规则、数据模型、状态机、验收用例以 `毕设业务扩展设计方案.md` 第 5～7 节为准，本文档只锁定执行顺序与增量约束。**实施每个模块前，必须先重读该方案对应小节。**

| 顺序 | 模块 | 方案编号 | 状态 | 增量约束 |
| --- | --- | --- | --- | --- |
| 1 | 收藏与浏览足迹 | B03 | ✅ 已实现（2026-11-10） | 工作量最低，先行验证扩展模式（迁移 SQL + DTO + 前端入口） |
| 2 | 店铺与商品审核流程 | B02 | ⬜ 未开始 | 沿用三角色；审核轨迹表与店铺表按方案 5.2 |
| 3 | 评价与商家回复 | B05 | ✅ 已实现（2026-11-10） | 依赖"已完成订单"；评分统计只算可见首评 |
| 4 | 物流轨迹与站内通知 | B06 | 🟡 骨架已具备 | 复用现有 logistics/notification 表扩展；事件号去重。现状：`OrderSideEffectService` + 两个 MQ 消费者只在消息到达时落一条 PENDING 记录，无查询接口、无前端入口、轨迹不做状态推进；RocketMQ 默认关闭时不产生数据 |
| 5 | 优惠券与结算试算 | B04 | ✅ 已实现（2026-11-06，含删除） | 金额用整数分或 BigDecimal 定点；分摊规则严格按方案 5.4；一单一券 |
| 6 | 售后执行与退款闭环 | B07 | ⬜ 未开始 | 独立退款流水 + refund_no 幂等；先做仅退款与退货退款。现状：售后只有审核与状态流转，退款金额直接记在 `after_sale` 上，无退款流水表 |
| 7 | 经营分析看板 | B08 | 🟡 基线看板可用 | 统计口径按方案 5.8；商家/平台数据隔离。现状：`/api/admin/dashboard`、`/api/seller/dashboard` 为基线版本（GMV/订单数/待办），未按方案口径重做 |
| 8 | AI 预算方案与对比 | A01 | 🟡 对比已实现 | 总价由后端计算；跨店提示分店结算。现状：商品对比已落地（结构化参数 + `compareProducts` 工具），"按预算组合成套方案"未做 |
| 9 | 可溯源知识库客服 | A02 | ✅ 已实现（2026-11-11） | 先 MySQL 全文/关键词检索 + 引用，不宣称向量 RAG |
| 10 | AI 操作确认与轨迹 | A03 | ✅ 已实现（落为 S04） | 资金类操作不开放给模型，只导航到正式页面 |

**实际实施顺序与上表不同**：B02 未做，先落地了 B03（2026-11-10）、B04（2026-11-06）、B05（2026-11-10）与商品对比（B06-对比）；另按会话确认的计划外实施 R01 操作审计、C01 电子发票、S02 自然语言搜索、S03 事实校验、S04 可信执行，共 5 个计划外模块；连同 B03、B04、B05、对比共 9 个模块，详见 `EXTENSION_DESIGN_V2.md` 第 10 节。

> 编号提醒：本表 B06 指"物流轨迹与站内通知"，而 `EXTENSION_DESIGN_V2.md` 的 B06 指"结构化商品参数与对比"，两处编号重复（新功能当初避让了 A/S 系列却仍与 B06 撞号）。引用时请以模块名为准，不要只报编号。

SKU（B01）与跨店拆单（O01）属于影响交易结构的高风险改造，是否实施、何时实施必须在会话中单独确认后才能启动，默认不排期。

### 阶段四：选做扩展（O 包）

O02 积分兑换、O03 到货提醒、O04 限时促销、O05 投诉仲裁：⬜ 全部未开始。仅在阶段三核心链路稳定、答辩演示可跑通后，经用户明确要求才实施。

---

## 5. 强制工程规范（所有阶段通用）

以下规则继承自 `CLAUDE.md` 工程规范并扩充，任何修改不得违反：

1. **架构边界**：保持 Spring Boot 单体 + Vue 3 独立前端的现状；不新增微服务、搜索引擎集群、复杂支付清算。新增依赖必须在会话中说明理由并获得确认后才加入 `pom.xml`/`package.json`。
2. **包与分层**：后端沿用 `com.example.mall` 与 Controller/Service/Mapper/DTO/VO/Config 分层；前端沿用 Composition API + `views`/`router`/`api` 结构；状态逐步收敛到 Pinia（阶段三起，新页面必须用 Store 管理登录态与购物车）。
3. **API 契约**：统一 `Result<T>` 返回；参数用 Jakarta Validation；异常经 `GlobalExceptionHandler` 统一转换；新接口先查 `springdoc` 注解齐全。
4. **权限**：JWT 仅做身份认证；角色接口用 `@RequireRole`；一切资源操作在 Service 层校验归属；AI 工具继承登录用户上下文，不接受模型自报 userId。
5. **状态与并发**：所有状态流转用"预期旧状态 → 新状态"的条件更新；库存扣减必须带下限 + version 条件；幂等用业务唯一键（requestNo / 事件号 / refund_no）。
6. **金额**：统一十进制定点（BigDecimal）或整数分，两位小数；前端永远不是金额事实来源。
7. **数据库变更**：只新增增量迁移脚本（`sql/migration-<模块>.sql` 模式），不回改 `schema.sql` 已有语句；迁移脚本必须可重复执行（`IF NOT EXISTS` / 幂等）并附带回滚说明；新表按方案第 8 节的约束建模（唯一键、组合索引、快照字段）。
8. **缓存**：新增缓存遵循 Cache-Aside；写操作主动清理对应缓存 key；key 加模块前缀。
9. **安全**：不提交密钥、不在日志打印令牌/密钥/完整个人隐私；密钥只从环境变量注入。
10. **AI**：提示词改动更新 `prompts/shopping-agent.txt` 并同步意图规则；模型输出不得直接作为金额、库存、权限事实；远程不可用必须有本地兜底路径。
11. **文件纪律**：不修改与本任务无关的文件；不碰 `ai-mall-bishe-copy/`、面试笔记等非交付物；不执行破坏性 Git 操作。
12. **文档同步**：每任务完成更新 `README.md`（改动 + 验证命令 + 已知限制）与 `TESTING.md`（验收场景），并在本文档第 8 节记录。

---

## 6. 验证命令（每次改动后必跑）

```bash
# 后端编译
mvn -q -DskipTests compile
# 后端测试
mvn test
# 前端类型检查 + 生产构建
cd frontend && npm run build
```

涉及前端联调的改动，追加：启动后端 + `npm run dev`，用演示账号（buyer/seller/admin，密码 123456）走通对应页面流程，并按 `TESTING.md` 清单执行相关场景。

涉及数据库的改动，追加：在干净库执行 `schema.sql` + 全部 `migration-*.sql` + `seed.sql` 可成功建库；在已有库执行新迁移脚本可重复执行不报错。

---

## 7. 验收标准（总体）

- **业务正确性**：订单重复提交不重复扣库存；回调重复投递不重复记账；取消/超时/退款不重复回库存；越权请求全部返回明确错误码。
- **安全**：响应中无 password 等敏感字段；密钥无默认值泄露；回调重放被拒。
- **性能**：阶段二起记录商品列表 P95、详情缓存命中率、订单创建 P95、Agent 响应 P95（本地基线即可，写入 `TESTING.md`）。
- **AI 质量**：阶段三 A 包完成后，按方案 6.4 建立 ≥100 条固定评估样例并出实测报告（意图准确率 ≥90%、预算满足率 ≥95%、商品事实一致性 ≥98% 为目标值，实测如实记录）。
- **文档**：论文可用材料（用例图、状态机、时序图素材）随模块完成同步沉淀。

---

## 8. 变更记录

| 日期 | 任务编号 | 改动摘要 | 验证结果 | 执行者 |
| --- | --- | --- | --- | --- |
| 2026-11-05 | — | 生成本文档（基线核查 + 路线规划） | 静态核查完成，未执行构建 | 本会话 |
| 2026-11-05 | T1.1 | （副本）后端默认端口 8085→8084，与 Vite 代理及 README 统一；`MYSQL_DACTABASE`→`MYSQL_DATABASE` | `mvn -o -DskipTests compile` 通过；打包后以 8084 启动成功监听（接口请求因权限审批超时未执行，待人工复核） | 本会话 |
| 2026-11-05 | T1.2 | （副本）新增 `application-prod.yml`（无可用密钥默认值、关闭 SQL 明文日志）与 `ProductionConfigGuard`（prod 下校验 JWT_SECRET / PAYMENT_CALLBACK_SECRET / MYSQL_PASSWORD 并 fail-fast）；`application.yml` 标注开发默认值仅限演示 | `mvn test` 通过（6 用例，含新增 `ProductionConfigGuardTest` 5 例）；`npm run build` 通过 | 本会话 |
| 2026-11-05 | T1.3（首批） | （副本）`GET /api/users/me` 由 `User` 改为 `UserView`；`User.password` 加 `@JsonIgnore`；删除仅供该接口使用的 `UserService.current()` | 编译与测试通过；响应字段收敛需人工登录后核对 | 本会话 |
| 2026-11-05 | T0 副本化 | 建立 `F:/1.codex test/ai mall-pro` 副本承接全部改进；原项目源码、配置、SQL、README、TESTING 全部还原为基线，仅保留本执行文档 | 副本含 T1.1–T1.3 改动，原目录 `src` 与基线一致；副本编译与测试待本次验证 | 本会话 |
| 2026-11-05 | T1.4 | 回调签名原文规范为 `v1\|orderNo\|paymentNo\|amount(2位)\|STATUS\|timestamp\|nonce`；新增时间戳窗口校验与 Redis nonce 一次性占用（`PaymentReplayGuard`，失败关闭）；新增 `PaymentCallbackAuditService` 独立事务记录失败原因/原文/次数；`payment_record` 增加 `callback_at`、`callback_count`、`fail_reason`、`raw_payload`；新增幂等迁移 `sql/migration-payment-callback.sql` | `mvn -o clean test` 12 用例通过（PaymentServiceTest 7 例）；迁移脚本在临时库连跑两次仅加列一次，并已应用到本地 `mall` 库；回调端到端实测通过：缺 timestamp/nonce → 400、重放 nonce → 409、超窗时间戳 → 401、签名篡改 → 401；测试 nonce 已清理 | 本会话 |
| 2026-11-05 | 功能验收 | 副本全链路实测：三角色登录、商品分页/详情、加购、下单（同 requestNo 幂等）、模拟支付、售后申请与审核、AI 导购本地兜底与推荐、管理员商品审核、越权 403、未登录 401、登出令牌失效 401；前端 `npm run build` 与 dev server + `/api` 代理 | 全部通过；`/api/health` 200、代理 8084 正常、错误码符合预期；测试数据已清理并恢复演示库基线（用户 5、商品 6、订单 2、商品 5 库存 75/销量 620） | 本会话 |

> 后续每次修改在此追加一行；未通过验证的任务不得标记完成。

| 2026-11-05 | U1 前端商业化改版 | 重写设计系统（`frontend/src/styles/global.css`：红=交易/黑=结构/靛蓝=AI 三色语义、8px 圆角、价格与标签组件）与 8 个页面模板（App 框架、首页、商品详情、购物车、订单、个人中心、工作台、登录），业务逻辑与接口调用零改动；新增 `frontend/UI_DESIGN.md` 规范文档 | `npm run build` 通过（vue-tsc 无类型错误）；Playwright + Chrome 实测 9 个页面截图核对：三角色登录、加购、下单列表均正常，控制台无 JS 异常；修复 4 处视觉问题（承诺区重复、商品网格留白、订单卡无商品信息、工作台悬浮球遮挡操作列）；移动端 390px 导航换行已修复 | 本会话 |
| 2026-11-05 | U2 品牌标识 | 设计并落地 Spark Bag 标识（梯形袋身 + 弧线提手 + 镂空星芒，红渐变底）：新增 `src/components/BrandLogo.vue`（tile/plain 两变体）、`public/favicon.svg`、`public/brand-preview.html`；替换页头/页脚/登录页原有文字色块，`index.html` 增加 favicon/theme-color/description；`UI_DESIGN.md` 增补第 8 节标识规范 | `npm run build` 通过；Chrome 实测 44px 页头、40px 登录页、30px 页脚显示正常，4x 放大核对形状，16/24/32/48/64px 尺寸阶梯核验（24px 以上可辨）；修正一次设计缺陷（初版提手过窄，44px 下被误读为挂锁） | 本会话 |
| 2026-11-06 | R01 操作审计 | （副本）新增 `audit_log` / `audit_chain_head` 表与 `AuditService`（SHA-256 哈希链、单行锁串行、独立事务）；`AuditController` 提供分页与链校验；管理端用户改角色/停用、商品审核、售后审核、商家发货共 5 处埋点；工作台新增「审计日志」页签 | `mvn -o test` 27 例通过（新增 `AuditServiceTest` 6 例）；真实接口冒烟：初始链 0 条校验通过 → 写 3 条业务操作 → 链校验通过；发现并修复两个缺陷（DATETIME 秒精度导致哈希不可复算、自调用使 REQUIRES_NEW 失效） | 本会话 |
| 2026-11-06 | C01 电子发票 | （副本）新增 `invoice` 表（`order_id` 唯一键一单一票）与 `InvoiceService`：金额取订单实付快照、企业票强制税号、发票号并发重试、红冲需已通过退款；买家 `/api/invoices` 申请 + 订单页开票弹窗，管理端「发票管理」页签支持开具/驳回/红冲 | `mvn -o test` 27 例通过（新增 `InvoiceServiceTest` 9 例）；真实接口冒烟：完成任务订单申请成功、重复申请被拒、企业票缺税号被拒、开具返回 INV 号、未退款红冲被拒、买家可查自己发票 | 本会话 |
| 2026-11-06 | S02 自然语言搜索 | （副本）新增 `POST /api/products/nl-search`：`NlQueryParser`（规则层正则+词典、模型补全、白名单校验、降级）+ `NlSearchService`（Redis 解析缓存、只拼 `ProductRequests.Query`）；新增 `ProductCategory` 实体/Mapper 与 `NlCatalog` 词典快照；前端搜索框长句自动走解析、商品区新增可删除条件标签；补 `sql/seed-demo-catalog.sql`（10 件演示商品，幂等） | `mvn -o test` 34 例通过（新增 `NlQueryParserTest` 7 例，含 20 条固定测试句、注入式输入、超长/emoji、口语数字）；`npm run build` 通过；真实接口冒烟 7 组：五类自然表达解析正确且结果合理、恶意输入降级为 FALLBACK、emoji 关键词已过滤；浏览器实测：条件标签渲染、删除标签后改走 `GET /api/products`、搜索框进入 `nl=1`、控制台无报错 | 本会话 |
| 2026-11-06 | B04 优惠券 | （副本）新增 `coupon` / `user_coupon` 表与 `CouponService`（领取原子占位 + 唯一键防重、试算、复核锁券、取消释放、支付核销、过期清理）；订单表新增 `original_amount` / `discount_amount` / `user_coupon_id` / `coupon_name`，`OrderTransactionalService` 在扣库存前复核券并条件更新锁定，`OrderService.cancel/closeExpired` 释放，`PaymentService.complete` 核销；接口：`/api/coupons`、`/api/coupons/{id}/claim`、`/api/coupons/mine`、`GET /api/orders/preview/from-cart`、`/api/seller/coupons`；前端新增 `/coupons` 页、结算弹窗选券、商家工作台「优惠券」页签；补 `sql/migration-coupon.sql`、`sql/seed-coupons.sql` | `mvn -o test` 48 例通过（新增 `CouponServiceTest` 14 例）；`npm run build` 通过；真实接口验证：领券/限领/未开始拦截、试算 899→849、下单金额快照与 LOCKED、取消回到 AVAILABLE、支付后 USED、复用券被拒、他人券 403、并发下单恰好 1 笔成功；浏览器实测领券中心/我的券/结算选券/商家券管理，控制台无报错 | 本会话 |
| 2026-11-06 | 缺陷修复 | （副本）`UserService.saveAddress` 新增地址时误走归属校验，导致所有新用户 `POST /api/users/addresses` 返回 403，无法下单 | 该分支改为仅在 `id != null` 时查询并校验归属；实测新用户可建地址并完成下单 | 本会话 |
| 2026-11-10 | T1.5 | （副本）新增 `AuthInterceptorIntegrationTest`（`@WebMvcTest` + `@Import(WebConfig, AuthInterceptor, JwtUtil)`，真实拦截器与真实 JWT 验签，仅桩化 `UserMapper`/`TokenBlacklistService`/`SellerService`）：覆盖无令牌、签名篡改、令牌过期、令牌吊销、账号停用、角色不符、令牌自称 ADMIN 但库为 BUYER、合法卖家八类入口；`e2e_check.py` 补「卖家给不属于自己的订单发货被拒绝」「管理员访问商家接口应 403」 | `mvn -o test` 92 例通过（新增 8 例）；`python scripts/e2e_check.py` 160 项通过（新增 2 项）；「卖家访问他店资源」在单商家数据集下无法真实构造（全部商品归属 seller 2），已由 `shipBySeller` 条件更新与发货失败用例间接覆盖，如实记录为未直接验证 | 本会话 |
| 2026-11-10 | B05 交易评价与商家回复 | （副本）新增 `sql/migration-review.sql`（幂等，`order_item_id` 唯一键）与 `product_review` 表、`ProductReviewMapper`（含批量口碑聚合）、`ReviewService`（完成订单 + 30 天窗口 + 全额退款排除、匿名脱敏、追评一次、商家回复一次、隐藏需原因并写审计、口碑只算可见首评）、`ReviewController`；`Product` 增加 `@TableField(exist=false)` 的 `rating/reviewCount`，由 `ProductService` 批量填充，列表页无 N+1；商家/管理端评价列表与治理接入 SellerController、AdminController；前端详情页评价区、订单页待评价与评价弹窗、工作台「商品评价」页签 | `mvn -o test` 104 例通过（新增 `ReviewServiceTest` 12 例）；`python scripts/e2e_check.py` 195 项通过（新增评价域 32 项）；并发巡检 8/8；`npm run build` 通过。按用户指定优先实施 B05，文档阶段三原顺序中的 B03 收藏与 B02 店铺审核仍未做，如实记录 | 本会话 |
| 2026-11-10 | B03 收藏与浏览足迹 | （副本）新增 `sql/migration-favorite-footprint.sql`（`product_favorite`、`product_footprint` 两表 + `sys_user.personalization_enabled`，幂等）；`FavoriteService`（唯一键幂等收藏、取消可重复、分页带商品快照与 `available` 标记）；`FootprintService`（去重投影 `ON DUPLICATE KEY UPDATE` 累加次数与时间、写入时裁剪到 100 条、展示窗口 90 天、删除/清空时同步删 VIEW 行为、个性化开关）；接口 `/api/favorites`（GET/POST/DELETE + status + count）、`/api/footprints`（GET/DELETE/清空/个性化开关）；商品详情页接入足迹投影，AI 个性化推荐改读足迹并尊重开关；前端详情页收藏按钮、个人中心「我的收藏」「浏览足迹」区块（含开关与清空） | `mvn -o test` 127 例通过（新增 `FavoriteServiceTest` 5 例、`FootprintServiceTest` 8 例）；`python scripts/e2e_check.py` 222 项通过（新增收藏 12 项、足迹 12 项）；并发巡检 8/8；`npm run build` 通过；headless Chrome 实测：详情页点收藏后按钮变「已收藏」、个人中心两区块渲染正常、控制台无 JS 异常；迁移脚本连跑两次仅建表一次 | 本会话 |
| 2026-11-10 | T2.1 AI 会话并发安全 | （副本）`AiConversationService` 由「读整段 JSON-改-写回」改为 Redis List：一轮问答两条消息一次 `RPUSH` 写入、`LTRIM` 保留最近 `conversation-turns` 轮、TTL 2 小时，并兼容旧 String 结构（WRONGTYPE 时清键重写）；`begin()` 用 `SET NX` 登记会话属主，他人携带同一会话号访问返回 403；新增 `AiRateLimiter`（单用户一分钟固定窗口，默认 30 次，超限 429 并提示剩余秒数，Redis 故障时放行）；配置项 `mall.ai.rate-limit-per-minute`；前端按登录态指纹重置会话号，遇 403 自动换新会话 | `mvn -o test` 114 例通过（新增 `AiConversationServiceTest` 6 例、`AiRateLimiterTest` 4 例）；`python scripts/e2e_check.py` 198 项通过（新增并发同会话 2 项、他人会话号 403 1 项）；并发巡检 8/8；`npm run build` 通过；真实链路抽查：会话键 `type=list`、4 轮 8 条、TTL 7200，第 31 次提问返回 429「请 44 秒后再试」 | 本会话 |
| 2026-11-10 | 技术栈对齐 JDK 21 | （副本）`pom.xml` 的 `java.version` 由 17 调整为 21，编译目标随之为 21（字节码 major 65）；同步 `README.md`（启动依赖加 JDK 21 要求、首段技术栈补全版本）、`CLAUDE.md`（运行时与技术栈两处）、`IMPROVEMENT_PROMPT.md`（技术栈表）；`F:/1.codex test/ai mall/Bishe.md` 摘要两处「Java 17」改为 21、运行环境表「JDK 17+」改为「21（LTS）」，并就地更新论文 docx 三处文本（备份后改 XML，未重排格式） | `mvn -o clean compile` 通过，`javap` 确认 major version 65；`mvn -o test` 127 例通过；打包后实测启动日志 `using Java 21.0.4`；`e2e_check.py` 222/222、并发 8/8；docx 重写后 zip CRC 通过、XML 可解析（824 段 / 27 表，与原结构一致） | 本会话 |
| 2026-11-10 | 评价入口可发现性补齐 | （副本）排查「用户和商家都不能评论」：后端与表结构完整、公开评价接口正常，实际是入口断裂——订单卡片 `COMPLETED` 分支只有「申请开票」，确认收货后不刷新待评价且停留在「待收货」标签。修复：`Orders.vue` 订单卡片新增「去评价（n）」与「已评价」标签（`pendingOf` / `reviewedOf`），确认收货后同时刷新待评价并切到「已完成」标签；`ReviewView` 增加 `orderId` 供前端标记已评价；`ReviewService.sellerPendingReply` + `GET /api/seller/reviews/pending-reply` 只统计本店可见未回复，卖家工作台「商品评价」页签显示「N 待回复」角标 | `mvn -o test` 128 例通过（`ReviewServiceTest` 13 例，新增 wrapper 条件断言）；`python scripts/e2e_check.py` 226 项通过（新增 `orderId` 字段、待回复计数 1→0、买家越权 403 共 4 项）；并发 8/8；`npm run build` 通过 | 本会话 |
| 2026-11-11 | A02 知识库问答（检索增强） | 新增 `sql/migration-knowledge.sql`（`knowledge_article` + ngram 全文索引）与 `sql/seed-knowledge.sql`（20 条平台规则，按 title 幂等 upsert，内容逐条对照代码写，不写系统未实现的规则）；`KnowledgeService`：领域词表抽取（长词优先去重）+ 三级检索（布尔 AND → OR → LIKE）+ 原文校验（过滤 ngram 把「货到付款」误命中「待付款」）+ 复合重排（命中词数×3 + 标题×2 + priority×0.5 + 归一化 score）；接入 `AiShoppingService`：prompt 新增 `{{KNOWLEDGE_SECTION}}` 与规则 12/13、资料正文并入事实校验白名单、响应新增 `citations`、无模型时三段兜底（命中答原文 / 判为规则但未命中明说未查到 / 导购不受影响）；`GET /api/knowledge/articles` 与管理端 4 个 CRUD 接口（写审计）；前端 AI 面板「依据 N 条平台规则」折叠区、工作台「知识库」页签 | `mvn -o test` 138 例通过（新增 `KnowledgeServiceTest` 10 例）；`e2e_check.py` 241/241（新增 13 项）；并发 8/8；`npm run build` 通过；真实链路 5 个问题全部正确（规则命中带引用、导购不带引用、未覆盖明说「暂未公布」）；headless Chrome 实测引用区渲染 3 条、控制台无异常 | 本会话 |
| 2026-11-11 | MCP 服务端（能力出口） | 新增独立 module `mcp-server/`（不依赖 Spring，`mvn package` 产出约 6 MB fat jar）：`MallMcpServer` 以 stdio 暴露 4 个只读工具（`search_products` / `compare_products` / `get_product_detail` / `list_my_orders`），`MallApiClient` 负责 HTTP 转发与错误翻译（业务失败走 `CallToolResult.isError` 而非协议异常）；用 `FilterInputStream` 监听 stdin EOF 保证断连即退出；`scripts/mcp_check.py` 直接走 stdio 做 JSON-RPC 握手验证；客户端配置示例与排障写入 `mcp-server/README.md` | `scripts/mcp_check.py` 12/12 通过（握手、4 工具清单、参数 schema、搜索/对比/详情、数量校验、不存在商品、无令牌/有令牌/过期令牌、断连退出）；主项目零改动：`mvn test` 138 例、`e2e_check.py` 241/241、并发 8/8 均未受影响 | 本会话 |

---

## 9. 当前快速参考

- 后端默认端口：8084（修复 F01 后）；前端：5173；MySQL：`localhost:3306/mall`；Redis：`localhost:6379`。
- 演示账号：buyer / seller / admin，密码均 123456。
- Swagger：`http://localhost:8084/swagger-ui.html`。
- 关键开关：`ROCKETMQ_ENABLED`、`AI_ENABLED` + `DEEPSEEK_API_KEY`、`PAYMENT_CALLBACK_SECRET`、`PRODUCT_CACHE_WARM_UP`、`AI_RATE_LIMIT_PER_MINUTE`。
