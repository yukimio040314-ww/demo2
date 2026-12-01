# 智能商城扩展功能设计（第二批：C/S/M/F/R/A 系列）

> 文档定位：`毕设业务扩展设计方案.md` 已定义 B01–B08（核心业务）、A01–A03（AI 特色）、O01–O05（选做）。
> 本文只设计**与之不重复**的第二批功能，编号用新前缀（C/S/M/F/R/A5+），避免与既有编号冲突。
> 实施纪律仍以 `IMPROVEMENT_PROMPT.md` 为准：改动只在副本 `ai-mall-pro`，原目录只读。

---

## 1. 为什么还要这一批

对当前代码做过实测后，剩余缺口集中在四类，既有的 B/A/O 都没覆盖：

| 现状事实 | 缺口 | 本文对应能力 |
| --- | --- | --- |
| `ProductService.page()` 只有 `name LIKE` + 分类/品牌/价格区间 + 4 种排序 | 中文搜索几乎不可用：搜"降噪耳机"命中不了"主动降噪 蓝牙耳机"；无纠错、无相关性排序、无零结果分析 | S01 搜索增强、S02 自然语言搜索 |
| AI 只有买家侧对话，无任何量化评估 | 论文说"效果好"没有证据，答辩一问指标就空 | A04 Agent 评测与效果看板 |
| 管理员/商家写操作只有业务表，无操作留痕 | 无法回答"谁在什么时候改了商品状态"，治理链路不闭合 | R01 操作审计 |
| 交易链路止于"确认收货"，无票据、无结算 | 电商闭环缺最后两环，B08 只能看到营收数字，看不到钱怎么结 | C01 电子发票、F01 商家结算 |
| 商家发布商品全靠手填标题/卖点/详情 | B 端 AI 完全空白，AI 只服务买家，价值叙事单薄 | A05 商家 AI 文案助手 |
| 无会员/成长体系，用户复购无激励 | 运营侧只有券（B04），缺长期留存抓手 | M01 会员成长与权益 |

一句话概括本批定位：**B 系列补业务广度，A01–A03 补 AI 深度，本批补"搜索质量 + AI 可度量 + 平台治理 + 资金闭环"**。

---

## 2. 新增功能总览

优先级：P1 建议做（性价比最高）；P2 有余力做；P3 备选。

| 编号 | 名称 | 类型 | 优先级 | 工作量 | 依赖 | 答辩价值 |
| --- | --- | --- | --- | --- | --- | --- |
| S02 | 自然语言搜索（NL2Filter） | 新增 | P1 | 中 | 无（复用现有 Query） | ★★★★★ 演示最直观 |
| A04 | Agent 评测与效果看板 | 新增 | P1 | 中 | 无 | ★★★★★ 论文证据链 |
| R01 | 操作审计与留痕 | 新增 | P1 | 低-中 | 无 | ★★★★ 工程与合规 |
| C01 | 电子发票 | 新增 | P1 | 低-中 | 订单已完成 | ★★★★ 闭环感强 |
| A05 | 商家 AI 文案助手 | 新增 | P1 | 低-中 | 无 | ★★★★ 补齐 B 端 AI |
| S01 | 搜索增强（分词/纠错/日志） | 完善 | P2 | 中 | S02 可复用其索引 | ★★★ |
| M01 | 会员成长与权益 | 新增 | P2 | 中-高 | 订单完成事件 | ★★★ 运营体系 |
| F01 | 商家结算与对账单 | 新增 | P3 | 高 | 订单+退款稳定 | ★★★★ 资金闭环（工期风险高） |
| R02 | 异常交易风控 | 新增 | P3 | 中 | 行为日志 | ★★★ |
| A06 | 评价智能摘要 | 新增 | P3 | 中 | B05 评价 | ★★★ |
| A07 | 用户偏好记忆与画像 | 新增 | P3 | 中 | 会话与行为 | ★★ 隐私议题 |
| E01 | 统一消息中心与通道抽象 | 完善 | P3 | 中 | B06 | ★★ |

---

## 3. 详细设计（P1 五项）

### 3.1 S02 自然语言搜索（NL2Filter）

**场景**：用户在搜索框输入"500 以内的降噪耳机，要销量高的"，系统把它解析成结构化查询条件，直接给出结果，并把解析结果以可删除的"条件标签"呈现。

**为什么值得做**：这是全套设计里**演示效果最好**的一项——一句话输入，结果立刻变化，且能看到"系统理解成了什么"，评委三秒内看懂价值。同时它天然引出"AI 输出必须可校验、可回退"的工程讨论，比纯聊天更有深度。

**接口**

```
POST /api/products/nl-search
body: { "query": "500以内的降噪耳机，销量高的", "page": 1, "size": 12 }
resp: {
  code: 0,
  data: {
    resolved: { keyword:"降噪", categoryId:3, brand:null, minPrice:null, maxPrice:500, sort:"sales" },
    chips: [ {"field":"maxPrice","label":"500 元以内","value":500},
             {"field":"keyword","label":"关键词：降噪","value":"降噪"},
             {"field":"sort","label":"按销量排序","value":"sales"} ],
    source: "LLM" | "RULE" | "FALLBACK",
    records: {...}, total: 37
  }
}
```

**实现结构**

1. **规则层先行（必做）**：正则/词典抽取价格（`500以内`/`500以下`/`500-800`/`千元内`）、类目词（映射 `product_category.name`）、品牌词（取 `product.brand` 去重集合）、排序词（销量/便宜/最新/贵）、关键词（去掉已识别片段）。
2. **模型层增强（有 key 时）**：把 `keyword 残句 + 类目/品牌候选列表` 交给 LLM，要求输出**严格 JSON**（字段名与枚举固定），Temperature 0。模型只做"补全与归类"，不生成自由文本。
3. **白名单校验（不可省）**：解析结果必须过一遍校验器——
   - 字段名只允许 `keyword/categoryId/brand/minPrice/maxPrice/sort`，多出的直接丢弃；
   - `categoryId` 必须存在且是叶子类目；`brand` 必须在库内品牌集合中，否则降级为 keyword；
   - 价格区间 `0 ≤ min < max ≤ 100000`，非法则丢弃该条件；
   - `sort` 只允许 `price_asc/price_desc/sales/default`；
   - 最终仍走 `ProductService.page()`，**永远拼不成 SQL 片段**。
4. **降级策略**：无 key、超时（>800ms）、JSON 解析失败 → 用规则层结果；规则层也空 → 退化为普通 `keyword` 搜索。响应里 `source` 字段如实告知。
5. **缓存**：`query` 归一化（去空白、小写、去标点）后作为 Redis key，缓存解析结果 10 分钟，避免同句反复调模型。

**边界与坑**

- 不能因为"自然语言"就绕过在售约束：`status=1` 必须由服务端硬编码，不允许由解析结果决定。
- 不能让模型返回 SQL 或 `orderBy` 字符串；排序只能是枚举映射。
- 价格语义要统一：`1000以内` 是 `maxPrice=1000`，不是 `minPrice`；"千元机"这类口语词建议进同义词表而非硬编码正则。
- 解析结果与用户手动改条件后的行为必须一致——前端改 chip 等于改 Query，重新走普通分页接口，不再调 AI。

**验收**

1. 固定 20 条测试句，规则+模型解析正确率 ≥ 80%（在 `nl-search` 单测里以表驱动断言）。
2. 未配置 API Key 时功能仍可用（`source=RULE`），不报错。
3. 恶意输入（`"1=1; drop table"`、超长 500 字、emoji 混排）不产生异常、不影响查询结果，均被降级为普通关键词。
4. 解析出的条件在前端可逐项删除，删除后结果立即按剩余条件刷新。

**工作量**：后端 1.5 天（规则层 0.5、模型层+校验 0.5、缓存与降级 0.5）；前端 0.5 天（搜索框 + chip 区）。

---

### 3.2 A04 Agent 评测与效果看板

**场景**：用一套固定评测集自动跑批 AI 导购/客服，产出报告：意图识别对不对、工具调没调对、有没有推荐超预算或已下架商品、P95 时延多少、单次成本多少。改一次 Prompt 就能对比前后差异。

**为什么值得做**：这是**论文层面最硬的一项**。绝大多数同类毕设只写"我用了大模型，效果不错"，一旦评委问"你怎么证明比基线好"，就答不上来。有了这套东西，可以直接给出表格和曲线。

**数据模型**

```sql
CREATE TABLE ai_eval_case (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  case_key VARCHAR(64) NOT NULL COMMENT '业务可读编号，如 GUIDE-001',
  input TEXT NOT NULL,
  context_json VARCHAR(1024) COMMENT '用户画像/预算/会话前文等',
  expected_intent VARCHAR(32) NOT NULL,
  expected_tools VARCHAR(255) COMMENT '逗号分隔的期望工具',
  forbidden_json VARCHAR(512) COMMENT '禁止出现的断言，如 推荐price>预算',
  tags VARCHAR(128) COMMENT 'guide/aftersale/compare/abnormal',
  enabled TINYINT DEFAULT 1,
  UNIQUE KEY uk_case_key (case_key)
);

CREATE TABLE ai_eval_run (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  agent_version VARCHAR(64) NOT NULL COMMENT '手工维护，如 prompt-v3',
  model VARCHAR(64),
  total INT, passed INT,
  intent_accuracy DECIMAL(5,4),
  tool_accuracy DECIMAL(5,4),
  violation_count INT,
  fallback_rate DECIMAL(5,4),
  p95_latency_ms INT, avg_tokens INT,
  started_at DATETIME, finished_at DATETIME
);

CREATE TABLE ai_eval_result (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  run_id BIGINT NOT NULL, case_id BIGINT NOT NULL,
  actual_intent VARCHAR(32), actual_tools VARCHAR(255),
  passed TINYINT, fail_reason VARCHAR(255),
  latency_ms INT, tokens INT,
  KEY idx_run (run_id)
);
```

**指标定义（必须写进论文，避免含糊）**

| 指标 | 定义 | 目标 |
| --- | --- | --- |
| 意图准确率 | `actual_intent == expected_intent` 用例占比 | ≥ 85% |
| 工具正确率 | 期望工具集合 ⊆ 实际调用集合 | ≥ 90% |
| 约束违反率 | 出现 `forbidden` 断言的用例占比（如推荐超预算、推荐下架品、承诺无条件退款） | = 0 |
| 兜底触发率 | `source=FALLBACK` 占比 | 有 key 时 ≤ 10% |
| P95 时延 | 端到端含工具调用 | ≤ 6s |
| 单次 token 成本 | 输入+输出 | 记录并对比 |

**关键设计决策**

- **断言用结构，不用文本相似度**：`expected_intent` 精确比对、`expected_tools` 集合包含、`forbidden` 用 JSON 路径断言（如 `$.suggestedProductIds[*].price <= $.context.budget`）。文本相似度断言极不稳定，会让人怀疑整套评测。
- **跑批入口与线上隔离**：单独 `EvalRunner`（`ApplicationRunner` + `--eval.run=true` 参数触发），跑完打 Markdown 报告到 `target/eval-report-{version}.md`，不影响 Web 服务。
- **离线模式**：`--eval.mock=true` 用固定桩响应跑通流水线，便于无 Key 环境和 CI。
- **结果落库而非只落文件**：只有落库才能做"两次 run diff"，这是论文里最有说服力的一张对比表。

**验收**

1. 评测集 ≥ 50 条，覆盖导购/对比/订单查询/售后/越界拒答/异常输入六类。
2. 一条命令跑完并生成报告；两次不同 `agent_version` 可 diff 出指标变化。
3. 人为注入一个"推荐已下架商品"的坏实现，评测必须能抓到（验证评测本身的敏感性，这点很关键）。

**工作量**：1.5–2 天（表+跑批 1 天、评测集编写 0.5 天、报告输出 0.5 天）。

---

### 3.3 R01 操作审计与留痕

**场景**：管理员改商品审核状态、封禁账号、裁决售后；商家改价、下架商品——每一笔都记录谁、何时、从哪个 IP、改前改后是什么，且记录本身不可被悄悄篡改。

**数据模型**

```sql
CREATE TABLE audit_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  actor_id BIGINT NOT NULL, actor_role VARCHAR(16) NOT NULL,
  action VARCHAR(64) NOT NULL COMMENT 'PRODUCT_APPROVE/USER_DISABLE/AFTER_SALE_AUDIT...',
  target_type VARCHAR(32), target_id VARCHAR(64),
  before_hash CHAR(64), after_hash CHAR(64) COMMENT '敏感字段摘要，不存明文',
  detail VARCHAR(1024) COMMENT '差异字段名与非敏感值',
  ip VARCHAR(64), user_agent VARCHAR(255), trace_id VARCHAR(64),
  prev_hash CHAR(64), hash CHAR(64) NOT NULL COMMENT 'sha256(prev_hash+本条内容)',
  created_at DATETIME NOT NULL,
  KEY idx_actor_time (actor_id, created_at), KEY idx_target (target_type, target_id)
);
```

**实现要点**

- 切面采集：自定义 `@Audited(action="PRODUCT_APPROVE", target="PRODUCT")` 注解 + AOP，在方法成功后写入；**失败的操作也记**（`detail` 标 `FAILED: 原因`），否则查不到"尝试过但被拒"的行为。
- 哈希链：`hash = sha256(prev_hash + actorId + action + targetId + detail + createdAt)`；每行记录前一行 hash，形成链。校验接口按时间顺序重算，任一行被改都能定位断点。
- 只记摘要不记明文：`before_hash/after_hash` 是对关键字段拼接后的 sha256，避免审计表变成敏感数据副本（改价记金额、封禁记状态，密码类字段一律不记）。
- 查询接口 `GET /api/admin/audit-logs`（仅 ADMIN，分页 + 按 actor/action/时间筛选）+ `GET /api/admin/audit-logs/verify`（链完整性校验）。

**边界与坑**

- 审计写入不能拖垮主业务：用 `REQUIRES_NEW` 独立事务（与 T1.4 的审计服务同一思路），或写入失败仅告警不抛异常——但要明确取舍并写进文档。**推荐**：管理端敏感操作强一致（失败即回滚业务），普通操作弱一致。
- 不要在切面里序列化整个实体（会泄露字段、撑爆表）；只记白名单字段。
- `prev_hash` 的取法在并发下必须串行：用单行 `audit_chain_head` 表 + `SELECT ... FOR UPDATE`，否则链会分叉。

**验收**

1. 管理员审核商品后，审计表出现一条含 actor/ip/trace_id 的记录，`trace_id` 与日志一致。
2. 直接 UPDATE 改掉某条 `detail`，校验接口报出断点行号。
3. 勾选"审计写库异常"模拟后，管理端操作按约定策略回滚或放行，行为与文档一致。

**工作量**：1 天。

---

### 3.4 C01 电子发票

**场景**：订单完成后买家申请开票（个人/企业），商家或平台开具，买家可查看、下载；退款完成后已开票据需红冲。

**数据模型**

```sql
CREATE TABLE invoice (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  order_no VARCHAR(32) NOT NULL,
  user_id BIGINT NOT NULL,
  type TINYINT NOT NULL COMMENT '1个人 2企业',
  title VARCHAR(128) NOT NULL,
  tax_no VARCHAR(32) COMMENT '企业必填',
  amount DECIMAL(12,2) NOT NULL COMMENT '取订单实付快照',
  email VARCHAR(128),
  status VARCHAR(16) NOT NULL COMMENT 'APPLIED/ISSUED/REJECTED/VOIDED',
  invoice_no VARCHAR(64), issued_at DATETIME,
  reject_reason VARCHAR(255), void_reason VARCHAR(255),
  created_at DATETIME,
  UNIQUE KEY uk_order (order_no) COMMENT '一单一票，防并发重复申请'
);
```

**关键规则**

- 可申请条件：订单 `status=COMPLETED`（或 PAID 且已确认收货）、无进行中的退款。**金额取订单表实付快照，绝不重算商品现价**。
- 企业票 `tax_no` 必填并按 15/18/20 位校验；抬头含空白/控制字符直接拒。
- 状态机：`APPLIED → ISSUED`（开票）/ `APPLIED → REJECTED`（驳回带原因）/ `ISSUED → VOIDED`（退款红冲，需先有退款成功记录）。
- 并发防护：唯一键 `uk_order` 兜底，两个请求同时提交只有一个成功，另一个返回"已申请"而非 500。
- 发票号生成：`INV + yyyyMMdd + 6 位序列`，序列从 Redis `INCR` 或在 `invoice_no` 唯一键下重试，不能靠 `count(*)+1`。
- "下载"用服务端生成 PDF（OpenPDF/iText）落对象存储或直接流式返回；**不存 PDF 二进制到数据库**。

**边界与坑**

- 跨店拆单（O01）未做前，一单一票成立；若将来拆单，粒度必须改为子单，`uk_order` 换成 `uk_sub_order`。
- 部分退款场景：一期只支持"整单退款才红冲"，部分退款不红冲但需在详情里提示——写清这个限制，比含糊实现更专业。
- 发票金额与订单金额不一致是最常见的审计问题，务必只取快照。

**验收**

1. 未完成订单申请开票被拒（400 + 明确文案）。
2. 同一订单并发两次申请，只有一条记录，另一次返回已存在提示。
3. 退款完成后已开票订单可红冲，状态变 `VOIDED` 且记录原因。
4. 企业票缺税号被拒；PDF 可下载且金额=实付。

**工作量**：1.5 天（表+流程 1 天、PDF 0.5 天）。

---

### 3.5 A05 商家 AI 文案助手

**场景**：商家填了商品名称、品牌、几个参数，点"AI 生成"，得到标题候选、卖点列表、详情分段文字，以及**违禁词告警**；确认后一键回填表单，不直接发布。

**接口**

```
POST /api/seller/ai/copywriting
body: { "name":"蓝牙耳机", "brand":"XX", "categoryId":3, "attributes":{"降噪":"主动降噪","续航":"30小时"}, "style":"专业" }
resp: { "titles":["..."], "sellingPoints":["...","..."], "description":"...", "warnings":[{"word":"最好","reason":"绝对化用语"}] }
```

**关键设计**

- **只产出草稿**：接口不落库，前端"应用到表单"，最终仍走 `POST /api/products` 的正常校验与审核流程。AI 不能绕过审核，这一点要在论文里明确写出来（AI 辅助 ≠ AI 决策）。
- 违禁词检查用本地词表（绝对化用语、医疗功效、虚假承诺），命中即高亮并在 `warnings` 返回；命中严重词时前端禁止一键填入。
- 结构化输入优于自由输入：把 `attributes` 作为事实来源传给模型，Prompt 明确"只能使用给定参数，不得编造参数"，减少幻觉。
- 降级：无 Key 时输出模板化文案（`{品牌}{名称}，{卖点1}·{卖点2}`），功能不塌。
- 用量控制：单商家每日调用上限（Redis 计数），防刷成本。

**验收**

1. 生成内容不出现词表内词汇，命中则 `warnings` 非空且前端拦截。
2. 无 Key 时返回模板文案，页面不报错。
3. 生成结果不得包含输入中不存在的参数（人工抽查 + 单测断言关键约束）。

**工作量**：1 天。

---

## 4. 详细设计（P2/P3 简版）

### 4.1 S01 搜索增强

- **索引**：`product` 的 `name/brand/description` 建 MySQL 全文索引并用 **ngram 解析器**（`WITH PARSER ngram`），不引入 Elasticsearch——毕设引 ES 会带来部署与运维成本，收益不成比例。
- **同义词表**：`search_synonym(word, canonical)`，如 `降噪→主动降噪`、`千元机→1000元以内`；启动时加载进内存，改词表需重载接口。
- **搜索日志**：`search_log(keyword, result_count, user_id, created_at)`，零结果 TOP20 做成"选品/词表运营"看板——这条最能体现"用数据驱动改进"。
- **排序**：`score = 0.6*相关性 + 0.3*销量归一化 + 0.1*上新时间`，与 S02 的 `sort` 枚举兼容（用户显式指定排序时以用户为准）。
- 验收：搜"降噪耳机"能命中名称不含"降噪"但描述含"主动降噪"的商品；零结果关键词可在后台统计到。

### 4.2 M01 会员成长与权益

- 表：`member_profile(user_id, growth, level)`、`member_level_rule(level, min_growth, discount_rate, free_shipping_threshold, point_rate)`。
- 成长值来源：订单完成事件（`order_no + action` 唯一键幂等），退款按比例回冲，**不允许为负**。
- 权益必须**快照到订单**：下单时把当时的折扣率/包邮门槛写进订单，避免用户升级后历史订单被重算。
- 与 B04 优惠券的叠加顺序必须固定并写死在一处：`商品金额 → 会员折扣 → 券 → 运费`，且订单表保存每一步金额，便于对账与申诉。
- 风险：这条会和券、积分、结算互相纠缠，**建议在 B04 完成后再做**，否则叠加规则会反复改。

### 4.3 F01 商家结算与对账单

- 表：`settlement_bill(seller_id, period_start, period_end, gross, refund_amount, commission, net_amount, status, paid_at)`、`settlement_item(bill_id, order_no, type, amount)`，唯一键 `(seller_id, period_start)` 防重复生成。
- 规则：T+7 账期；候选 = 已确认收货且未结算订单；当期退款作为负项扣减；跨期退款进下一期负项。
- 状态机：`PENDING → CONFIRMED → PAID`，仅 ADMIN 可确认与打款。
- 验收：`sum(settlement_item.amount) == bill.net_amount`（用 SQL 断言，不能靠肉眼）；重复触发不产生第二张单。
- **工期警告**：它依赖订单/退款/抽佣三套规则完全稳定，一旦前面还在改，结算数一定对不上。**建议放到最后，或只做"对账单生成 + 展示"不做打款**。

### 4.4 备选池（一句话版）

| 编号 | 名称 | 说明 | 建议 |
| --- | --- | --- | --- |
| R02 | 异常交易风控 | 同 IP 高频下单、退款率异常打分，进人工复核队列 | 规则版即可，勿上模型 |
| A06 | 评价智能摘要 | 依赖 B05，差评聚类 + 原因标签 | B05 完成后再看 |
| A07 | 用户偏好记忆 | 长期偏好卡片，可查看可删除 | 隐私议题好写，但边界复杂 |
| E01 | 统一消息中心 | 站内/邮件/Webhook 通道抽象 + 模板 + 重试幂等 | 工程性强但演示平淡 |
| C03 | 自动确认收货 | 复用 `OrderTimeoutService`，发货后 N 天自动完成 | 半天工作量，可顺手做 |
| C04 | 收藏降价提醒 | 依赖 B03，价格快照比对触发通知 | 顺手，但依赖 B03 |

---

## 5. 组合包与排期建议

不要全做。按剩余时间选一个包：

**包 A：答辩效果最优（约 5 天，推荐）**
`S02 自然语言搜索` + `A04 Agent 评测` + `R01 审计`
→ 一条"AI 理解用户意图 → 有量化评测背书 → 全程可审计"的完整叙事，且三者互不阻塞、都不依赖未完成的 B 系列。

**包 B：业务闭环最优（约 4 天）**
`C01 电子发票` + `C03 自动确认收货` + `A05 商家文案`
→ 交易链路真正走到"收货 → 开票"，B 端也有 AI 亮点。

**包 C：运营体系最优（约 6 天，风险高）**
`M01 会员` + `F01 结算`
→ 叙事完整（留存 + 分账），但强依赖 B04/B07 稳定，建议只在核心业务全部收口后做。

**穿插原则**：包内功能彼此独立，可并行；与既有 `IMPROVEMENT_PROMPT.md` 的 P0/P1 阶段冲突时，**先做 P0/P1**——安全与稳定性欠债的代价高于少做一个扩展功能。

---

## 6. 不建议做的（陷阱清单）

| 功能 | 为什么不做 |
| --- | --- |
| 秒杀 / 拼团 / 直播带货 | 每一个都是独立的高并发课题，会吞掉全部工期，且与现有库存模型冲突；O04 已明确标注为此类风险 |
| 以图搜图 | 需要 CLIP 类模型 + 向量库 + 图库冷启动，答辩演示易失败，收益与投入不成比例 |
| 多仓库存 / 智能分仓 | 会把库存模型从"单行扣减"改成"分配 + 调拨"，牵连下单、售后、结算全部逻辑 |
| 拆分为微服务 | 毕设单体足以说明问题，拆分会把时间耗在注册中心、网关、链路追踪上，业务深度反而变浅 |
| 接真实支付渠道 | 合规与资质问题，且无法在答辩环境演示；现有 HMAC 签名回调已足够体现"支付集成"的工程要点 |
| 引入 Elasticsearch / Kafka | 与 MySQL / RocketMQ 能力重叠，多一个有状态中间件就多一处答辩现场翻车点 |

---

## 7. 实施纪律（沿用既有约束）

1. 每项功能先加**增量迁移 SQL**（`sql/migration-*.sql`，用 `information_schema` 守卫保证可重复执行），不改 `schema.sql` 历史结构。
2. 状态流转一律条件更新（`UPDATE ... WHERE status=?`），禁止先查后改。
3. 金额一律 `BigDecimal` + 两位小数，禁止 `double`。
4. 新增 AI 能力必须**有降级路径**（无 Key / 超时 / 解析失败时的确定性行为），否则不许合入。
5. 每项完成后在 `IMPROVEMENT_PROMPT.md` 变更记录表追加一行，写明验证命令与真实结果；未跑通不得标记完成。
6. 每项至少 1 个单测覆盖核心规则（并发/边界/降级各一条更佳）。

---

## 8. 与论文/答辩材料的对应

| 章节 | 可直接引用的产出 |
| --- | --- |
| 需求分析 | 本文第 1 节缺口表（现状事实 → 缺口 → 对策） |
| 系统设计 | S02 的"规则层 + 模型层 + 白名单校验"三段式；A04 的指标定义表 |
| 关键技术 | 白名单校验与降级（AI 可控性）、哈希链审计（防篡改）、发票快照（金额一致性） |
| 系统实现 | 各功能的表结构与状态机图 |
| 系统测试 | A04 的评测报告（两次 run 对比表）+ 各功能验收清单 |
| 特色与创新 | "AI 输出必须过结构校验并可回退"这一原则，比"我用了大模型"有说服力得多 |

---

## 9. 待确认决策

1. 选 **包 A / 包 B / 包 C** 中的哪一个（或指定具体功能组合）？
2. A04 评测集是否由我用种子商品数据自动生成 50 条初版，你再人工修订？
3. 是否接受 S01 用 MySQL ngram 全文索引而不引入 Elasticsearch？
4. F01 结算是否需要"打款"动作，还是只做到"对账单生成 + 确认"？

---

## 附：变更记录

| 日期 | 版本 | 内容 |
| --- | --- | --- |
| 2026-11-05 | v1 | 首版：完成缺口分析、12 项功能总览、5 项详细设计、3 项简版、组合包与陷阱清单 |

---

## 10. 实施状态（滚动更新）

更新于 2026-11-25。状态口径：✅ 已实现且可演示；🟡 部分实现（有代码但链路未闭环）；⬜ 未开始。

| 编号 | 状态 | 交付内容 | 未做部分 |
| --- | --- | --- | --- |
| R01 操作审计 | ✅ 已实现 | `audit_log` + `audit_chain_head` 两表；`AuditService`（独立事务、单行锁、SHA-256 哈希链）；`AuditController`（分页查询 + 链校验）；管理端 3 处、售后审核、商家发货共 5 个写操作已埋点；工作台新增「审计日志」标签页，含"校验完整性"按钮 | 审计记录导出（CSV）；管理员查看他人订单等敏感读操作的留痕 |
| B03 收藏与浏览足迹 | ✅ 已实现 | `product_favorite`（`user_id+product_id` 唯一键）与 `product_footprint`（行为去重投影，`view_count`/`last_viewed_at`）两表；`FavoriteService`（幂等收藏与取消、分页带商品快照与 `available` 标记、下架条目保留）；`FootprintService`（浏览 upsert 累加、超 100 条裁剪、90 天窗口、删除/清空同步删除 `VIEW` 行为、`sys_user.personalization_enabled` 开关）；接口 `/api/favorites`、`/api/footprints`；详情页埋点接入足迹，AI 个性化推荐改读足迹；前端详情页收藏按钮、个人中心两个区块 | 未做：收藏分组与备注、足迹按类目筛选、足迹导出；个性化开关只影响 AI 推荐，首页「为你推荐」仍是销量排序 |
| B04 优惠券（店铺满减券） | ✅ 已实现 | `coupon`（模板）+ `user_coupon`（持有券，`AVAILABLE/LOCKED/USED/EXPIRED`）两表；`CouponService`（领取占位、试算、复核锁券、释放、核销、过期清理）；买家 `/api/coupons`、`/api/coupons/{id}/claim`、`/api/coupons/mine`，试算 `GET /api/orders/preview/from-cart`，商家 `/api/seller/coupons`；订单表新增 `original_amount/discount_amount/user_coupon_id/coupon_name`；前端 `/coupons` 页 + 结算弹窗选券 + 商家工作台券页签 | 未做平台券 / 跨店叠加 / 积分抵扣；未做"退款返券"（按设计首期不返）；未做券的编辑（名称/金额/时间建后不可改）；删除已支持：无人领取物理删除、已领取软删除隐藏且已发券仍可用至过期 |
| B06 结构化商品参数与对比（编号与业务扩展方案的 B06 物流通知重名） | ✅ 已实现 | `product_spec`（EAV：`spec_key/spec_value/unit/compare_direction/sort_no`，唯一键 `product_id+spec_key`）；`ProductSpecService`（参数对齐、缺失标记、按方向判优、并列返回全部最优）；`GET /api/products/compare?ids=` 与 `GET /api/products/{id}/specs`；Agent 新增 `compareProducts` 工具，`PRODUCT_COMPARE` 意图与 `localReply` 兜底均走结构化对比；前端首页「加入对比」+ 悬浮对比条 + `CompareDialog`（差异高亮、最优标记、缺失显示暂无数据）；`sql/migration-product-spec.sql` + `sql/seed-product-spec.sql`（耳机类目 3 件商品各 6 项参数） | 仅耳机类目维护了参数，其余类目为空（跨类目对比时显示暂无数据）；`compare_direction` 为 NONE 的维度（重量/佩戴/快充）不做判优；未做参数的后台维护界面（目前靠 SQL 种子）；未与 AI 评测集联动 |
| B05 交易评价与商家回复 | ✅ 已实现 | `product_review`（`order_item_id` 唯一键，一明细一条首评；`rating/content/anonymous/status/hide_reason/reply_*/append_*`）；`ReviewService`（完成订单 + 30 天窗口 + 全额退款排除、追评一次、商家回复一次、隐藏需原因、口碑只算可见首评）；`Product` 增加非持久字段 `rating/reviewCount`，由 `ProductReviewMapper.ratingOf` 批量聚合填充（列表无 N+1）；接口 `GET /api/products/{id}/reviews`、`POST /api/reviews`、`GET /api/reviews/mine`、`POST /api/reviews/{id}/append`、`POST /api/reviews/{id}/reply`、`GET /api/seller/reviews`、`GET /api/admin/reviews`、`PUT /api/admin/reviews/{id}/status`；前端商品详情评价区（评分分布 + 列表 + 追评/回复展示）、订单页待评价提示与评价弹窗、工作台「商品评价」页签（商家回复 / 管理员隐藏恢复）、订单卡片「去评价」/「已评价」、确认收货后自动切页、卖家「N 待回复」角标 | 无图片上传能力，首期只做星级 + 文字；评价期限固定 30 天未做成配置；举报受理无独立工单，管理端按评价直接隐藏；口碑为实时聚合，未做缓存（商品列表每次多一条 GROUP BY 查询，数据量大时需加缓存或冗余字段） |
| B07 售后退款流水 | ✅ 已实现 | `refund_record` 表（`after_sale_no` 唯一键，一单一笔）；售后审核通过时 `RefundService` 写流水并快照商家/订单/金额，换货不计账；`GET /api/after-sales`、`GET /api/after-sales/review` 返回的售后单带 `refundNo`（一次 IN 查询批量回填），退款金额口径统一改读流水；流水写入成功后把已退金额与 `refund_status`（FULL/PARTIAL）回写到订单，订单列表不再出现"钱退了仍显示待发货" | 退款渠道固定 MOCK，未接真实退款；退款不回补库存也不返券（需人工或独立流程）；售后列表未分页 |
| B06-物流轨迹（与本表 B06 结构化参数同名不同模块） | 🟡 部分实现 | 发货时写承运商、运单号、发货时间（可指定，缺省生成演示单号）；`GET /api/orders/{id}/logistics` 返回真实节点；确认收货置 `DELIVERED`；商家/管理端订单列表批量回填单号；前端订单详情展示物流块 | 只有发货、签收两个节点，没有中转轨迹（需要快递公司接口，演示环境无对接资质）；下单时不再预占物流行 |
| B02 店铺入驻与审核 | ✅ 已实现 | `shop` 表（`uk_shop_seller` 一人一条）；`POST /api/shop/apply`（仅 BUYER 可提交，待审核时拒绝重复提交，被拒后 `reopen` 复用原记录）；`GET /api/shop/mine` 返回店铺状态与当前角色；`GET /api/admin/shops`、`POST /api/admin/shops/{id}/audit`；审核通过时同一事务把 `sys_user.role` 由 BUYER 升级为 SELLER，角色已被改动则整笔回滚；个人中心「我要开店」+ 工作台「店铺审核」页签 | 只有单店铺单角色，没有店铺资料维护、店铺主页与装修；审核通过后不能撤销回买家；未做商家入驻协议与资质上传 |
| 经营分析（商家与平台） | ✅ 已实现 | `StatsMapper` 全部聚合 SQL：实收、退款、净收入（实收 − 实退）、已支付订单数、退款笔数、近 7 天成交/退款走势（服务端补零）、商家 TOP 5 商品；商家看板不再整表读取商品与订单；前端工作台新增"经营分析"区块 | 只有金额与单量，没有转化漏斗、客单价趋势、类目维度；平台看板不做 TOP 商家 |
| 列表分页 | ✅ 已实现 | `GET /api/orders`、`/api/admin/users`、`/api/admin/products`、`/api/admin/orders`、`/api/products/seller/mine`、`/api/seller/orders` 全部返回 `PageResult`（`page`/`size`/`records`/`total`），`size` 上限 50–100；订单页签计数改走 `GET /api/orders/summary` 一条 GROUP BY；AI 工具查订单改为 SQL `LIMIT` | 售后审核列表仍整表返回；前端只做了页码切换，没有搜索框与排序；管理端订单不支持按时间范围筛选 |
| 商品软删除 | ✅ 已实现 | `product.deleted` + `@TableLogic`：删除只置标记，`ProductService.delete` 不再删库存行；原生 SQL（`countAll` / 品牌词典 / 商家商品计数）显式加 `deleted = 0`，其余 JOIN `product` 的历史统计不加过滤，保证已删商品的历史销售额不丢 | 已删商品不提供恢复入口；软删后同名的商品可以重复创建，但没有回收站与审计记录 |

| S04 Agent 可信执行 | ✅ 已实现 | 工具轨迹：`LangChainShoppingTools` 每个工具经 `trace()` 包裹，记录工具名/入参摘要/结果摘要/耗时/成败，随 `AiChatResponse.toolTrace` 返回并在前端以标签展示；写操作两段式：`prepareAddToCart` 只生成草稿（Redis `mall:agent:action:{userId}:{token}`，TTL 10 分钟），`POST /api/ai/actions/{token}/confirm` 由用户触发，`delete` 抢占保证一次性（并发后到者 409），执行前复查上下架与库存；事实校验未通过时不提供写操作入口；前端 AI 面板渲染"待确认操作"卡片与工具轨迹标签 | 目前只把"加入购物车"纳入闸门，售后申请、取消订单、下单仍是直接调用；工具轨迹只在模型路径产生，兜底路径为空数组；草稿未落库，Redis 不可用时直接拒绝加购（503） |
| S03 回答事实校验 | ✅ 已实现（2026-12-01 加固） | `AnswerFactGuard`：允许值来自事实与用户输入（含两两之和），并新增「事实金额 × 1–50 件」以放行"3 件共 897 元"这类合法合计；扫描回复中的金额/库存/订单号，越界即判定幻觉，整条回复作废并降级为事实渲染；新增**价格归属校验**：一句话只提到一款商品时，若金额正好是另一款的价格，判为张冠李戴（全局白名单抓不到这类错配）；判断类措辞（更适合/保证/性价比最高）单独返回 `unverifiedClaims`，只标注不阻断；`AiChatResponse` 增加 `factTrusted`/`factIssues`/`modelRejected`，前端在被拦时提示"已改用规则回答"，日志按 WARN 留痕 | 仍只校验可结构化的量，商品名、参数、"包邮/7 天无理由"等承诺不校验；`unverifiedClaims` 是词表匹配，同义说法会漏；`modelRejected` 只有运行期信号，没有持久化统计；跨商品校验依赖事实里"商品ID=…，名称=…，价格=¥…"的行格式，格式变了会静默失效 |
| S02 自然语言搜索 | ✅ 已实现 | `POST /api/products/nl-search`：`NlQueryParser`（规则层 + 模型补全 + 白名单）、`NlSearchService`（Redis 解析缓存 10 分钟、降级）、`NlFilterValidator` 逻辑内置于 `sanitize/fillGaps`；前端搜索框自动识别长句、商品区顶部条件标签可逐项删除；新增 `product_category` 实体与 Mapper 作为类目词典来源；`sql/seed-demo-catalog.sql` 补 10 件演示商品 | 同义词表与类目词典是静态配置，未做后台维护界面；未接分词/纠错（S01）；类目为一级类目，粒度较粗时结果偏宽 |
| C01 电子发票 | ✅ 已实现（不含 PDF） | `invoice` 表（一单一票唯一键）；`InvoiceService`（快照金额、状态机 APPLIED→ISSUED→VOIDED / REJECTED、发票号生成与并发重试、红冲需已通过退款）；买家申请接口 + 订单页开票弹窗；管理端「发票管理」标签页（开具/驳回/红冲） | PDF 文件生成（当前返回结构化记录，由前端展示）；按子单开票（依赖 O01 拆单） |
| A02 可溯源知识库客服 | ✅ 已实现 | `knowledge_article` 单表 + ngram 全文索引；`KnowledgeService`（领域词抽取 + 布尔/OR/LIKE 三级检索 + 原文校验 + 复合重排）；20 条平台规则种子；`/api/ai/chat` 返回 `citations`，管理员可增改与上下线并写审计；AI 面板展示「依据」折叠区 | 不做向量检索（DeepSeek 无 embedding 接口，20 条规则不值当另起模型服务）；不做文档上传解析；不做多轮指代消解；不宣称零幻觉，文字幻觉靠引用标注让用户核对 |
| A04 Agent 评测与效果看板 | ⬜ 不做（2026-11-25 评估） | — | 结论：不做。理由：产物是论文材料而不是系统能力；50 条用例的"标准答案"由开发者自拟，可辩护性弱；同样的工时投在交易链路断点上演示收益更高。现有 `factTrusted`、`factIssues` 与工具轨迹保留，作为零散观测点 |
| A05 商家 AI 文案助手 | ⬜ 未开始 | — | 商品标题/卖点/详情文案生成与合规过滤均未做 |
| S01 搜索增强（分词/纠错/日志） | ⬜ 未开始 | — | 依赖 S02 的关键词链路已就绪，分词、纠错、搜索日志与相关性排序未做 |
| M01 会员成长与权益 | 🟡 部分实现 | 积分闭环：支付成功按"消费 10 元 1 分"发放（`PointsService` 读余额/累计/最近明细，`GET /api/users/me/points`），流水按订单号唯一键幂等，MQ 关闭时由主流程同步补发；个人中心展示余额与明细 | 等级/成长值/权益兑换/积分抵扣下单均未做；积分目前只进不出 |
| F01 商家结算与对账单 | ⬜ 未开始 | — | 结算周期、对账单、打款动作均未做 |
| R02 异常交易风控 | ⬜ 未开始 | — | — |
| A06 评价智能摘要 | 🟡 部分实现（2026-11-25） | 按设计口径「差评聚类 + 原因标签」落地为**规则聚类**：`GET /api/products/{id}/review-insight` 把可见首评按好评（4–5 星）/差评（1–2 星）分开，命中固定词表（16 类，如音质/续航/物流/包装/客服售后）后按提及条数取 TOP3，每个要点附一条原文摘录；最多扫最近 200 条，3 星不参与聚类；商品详情页展示一句话结论 + 标签与条数，悬停可看原文 | 词表外的表述聚不出来（如"用着一般"），新增品类要补词；没有时间衰减与差评原因的多标签归并；不调用模型，因此不具备改写与归纳能力——这是刻意的取舍：同一批数据结果恒定、可写断言、可回溯原文 |
| A07 用户偏好记忆与画像 | ⬜ 未开始 | — | 现只有 `user_behavior` 原始行为与 T2.1 的短期会话历史，无长期画像 |
| E01 统一消息中心 | 🟡 部分实现 | 订单类站内消息闭环：下单与支付成功各写一条（订单号+类型唯一键幂等），`GET /api/notifications`、`POST /api/notifications/{id}/read`、`POST /api/notifications/read-all`，个人中心可查看并标记已读 | 非订单类消息（系统公告/营销）未做；无推送与未读角标入口；消息类型仅 ORDER_CREATED / ORDER_PAID |
| MCP 服务端（能力出口） | ✅ 已实现 | 独立 module `mcp-server/`：stdio 传输、4 个只读工具（搜索/对比/详情/订单）、令牌原样转发给现有 `AuthInterceptor`、业务失败以 `isError` 返回；`scripts/mcp_check.py` 12 项验证 | 未做写操作（站内两段式闸门无法在外部客户端承载）；未做 SSE / Streamable HTTP 传输；未做多租户与调用配额 |

**编号来源提醒**：B04 优惠券、B05 评价、B06-物流通知、B03 收藏、B02 店铺审核、B07 退款、B08 看板来自《毕设业务扩展设计方案》；本文档只登记它们的实际进度。其中「B06」在两份文档里指向不同模块（本文档表内的 B06 是"结构化参数与对比"这一新功能，业务扩展方案的 B06 是"物流轨迹与站内通知"），引用时请以模块名为准。S03、S04 是实施过程中新分配的编号（事实校验、可信执行），不属于原 12 项。

**不在本表范围**：阶段一/二的安全与稳定性改造（T1.1–T1.5、T2.1–T2.5）记录在 `IMPROVEMENT_PROMPT.md`。当前 T1 全部完成、T2.1 完成，T2.2/T2.3 未开始，T2.4/T2.5 部分完成。

### 实施中发现并修复的缺陷

| 问题 | 现象 | 根因 | 修法 |
| --- | --- | --- | --- |
| 审计链"永久不通过" | 刚写入的记录，链校验立刻报"摘要不符" | 哈希计算使用带纳秒的 `LocalDateTime`，而 MySQL `DATETIME` 只保存到秒，回读后重算必然不同 | 写入前 `LocalDateTime.now().withNano(0)`，保证内存值与落库值一致 |
| 审计事务未生效 | `record()` 内部自调用同类方法，`REQUIRES_NEW` 被绕过，审计会随业务回滚 | Spring AOP 代理的自调用限制 | 两个 public 入口各自标注 `@Transactional(REQUIRES_NEW)`，实际写入抽成私有方法 |

### S02 实施中的问题与取舍

| 问题 | 现象 | 修法 |
| --- | --- | --- |
| 口语数字识别不出 | "一千五以内"被当成 1005、"三百五"被当成 305 | `chineseToInt` 对"千/百"后跟裸数字的口语写法按降一级处理（千→百、百→十） |
| 类目词吃掉关键词 | "降噪耳机"里"降噪"被当作类目词整体剔除，关键词只剩"耳机" | 属性词（降噪、蓝牙）从类目同义词表移除，只保留真实品类名；等长词按字典序兜底，避免 `Map` 顺序导致解析结果不稳定 |
| 一句里同时有上下限 | "100 元以上 300 元以下"只取到上限 | 上限与下限分别抽取，各自匹配后再合并 |
| 解析缓存"看起来没生效" | 改了规则后接口返回旧结果 | 属实是缓存：`redis-cli del` 在管道里被 `redis-cli` 自己吃掉 stdin 导致没删掉，改用 `xargs` 后确认；接口行为本身正常 |

**取舍**：类目词被吸收后不再作为关键词（与设计一致），因此当类目粒度粗时结果会偏宽——例如"千元以内的咖啡机"会返回整个家居类目。当前靠"删除分类标签"让用户自己放宽/收紧，长期应由 S01 的分词与相关性排序解决。演示前若商品数量少，先执行 `sql/seed-demo-catalog.sql`。

### B04 实施中的问题与取舍

| 问题 | 现象 | 修法 |
| --- | --- | --- |
| 新用户无法新增收货地址（**既有缺陷**） | `POST /api/users/addresses` 返回 403"无权操作该地址"，导致新注册用户永远下不了单 | `UserService.saveAddress` 新增分支也走了归属校验：新建时 `userId` 为 null，被判定为"他人地址"。改为仅在 `id != null` 时查询并校验归属，查不到返回 404 |
| 券锁定与订单主键的先后 | 锁券需要 `order_id`，但订单还没插入 | 事务内先按试算结果算金额并插入订单，再用条件更新锁券；锁失败直接抛异常，订单、库存、券占位一起回滚 |
| 试算金额被前端篡改的风险 | 若让前端传金额，可以 1 元买 899 的商品 | 试算与下单都只接受 `userCouponId`，金额一律由服务端按商品价格快照重算；订单表存原价/优惠/应付三份快照 |

### 设计取舍说明

- **审计用显式埋点而非 AOP 切面**：调用点仅 5 处，显式调用可读性与可调试性更好，也不需要引入 `spring-boot-starter-aop`。若后续埋点超过 15 处，再考虑切面化。
- **审计失败不阻断业务**：写审计抛异常时只记录应用日志（`AuditService` 内 try/catch），避免"留痕失败导致业务不可用"。代价是极端情况下可能丢一条记录，已在代码注释中标明。
- **发票不生成 PDF**：避免为毕设引入 PDF 渲染依赖与字体问题；发票数据结构完整，后续接 PDF 只需在 `issue` 后追加渲染步骤。
