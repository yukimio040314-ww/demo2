# 项目优化分析

分析日期：2026-11-24　　分析范围：`src/`（184 个 Java 文件 / 12309 行，其中主代码 163 文件 9001 行、测试 21 文件 3308 行）、`frontend/src`（17 个文件 / 4829 行）、`sql/`、`mcp-server/`、`pom.xml`、配置与构建产物
分析方式：只读代码审阅 + 实际执行测试。本文所有结论均标注证据位置；无法验证的内容单独标注。

> **落地情况**：本文 P0 全部、P1 的 1/2/4/5/6/7/10、P2 的 1/2 已按分析改动完成，
> 详见文末「十、实施记录」。P0-5（版本控制）与 P1-3/8/9、P2-3/4 未做，原因也记在该节。

---

## 一、实际验证过的基线

以下为本次实际执行的结果，不是引用文档：

| 项目 | 命令 | 结果 |
| --- | --- | --- |
| 后端测试 | `mvn -o test` | **Tests run: 185, Failures: 0, Errors: 0**，BUILD SUCCESS，耗时 41.7s |
| 前端产物 | 检查 `frontend/dist/assets` | 单文件 `index-DgWTxR4w.js` **1,236,360 字节**、`index-BSe-5AFN.css` **440,056 字节**，无其它 chunk |
| 代码规模 | 遍历统计 | 12.3k 行（主代码 9001 / 测试 3308），最大文件 `NlQueryParser.java` 639 行 |

测试期间观察到一条真实告警（8 次）：

```
WARN com.example.mall.service.NlQueryParser : 搜索词典刷新失败，沿用旧快照:
can not find lambda cache for this entity [com.example.mall.entity.Product]
```

单元测试无 MyBatis 上下文，属预期噪声，不是缺陷。但它暴露了 `NlQueryParser` 的异常处理与缓存时序问题（见 P1-10）。

未执行：`scripts/e2e_check.py`、`concurrency_check.py`、`mcp_check.py`、`npm run build`（需要 MySQL/Redis/Node 环境，本次未启动依赖服务）。因此**接口级与并发级结论沿用文档声明，未在本轮复验**。

---

## 二、项目实际形态

前后端分离的单体电商，核心不是"又一个 CRUD 商城"，而是把交易链路做成了有两段式写闸门、有降级路径、有事实校验的系统：

| 层 | 实际情况 |
| --- | --- |
| 交易 | `product_stock` 为库存权威表，`WHERE stock >= n` 条件扣减，`product.stock` 是同事务投影；订单以 `(user_id, request_no)` 唯一键幂等 |
| 支付 | HMAC-SHA256 固定字段序签名 + 时间戳窗口 + Redis nonce；失败留痕进 `payment_record` |
| Agent | `ShoppingPipeline` 编排四段（需求理解→检索→比较→服务），检索/打分是确定性代码，模型只做"理解"和"表达"；文案过 `AnswerFactGuard`；任一阶段异常退回单 Agent |
| 写操作 | AI 加购与下单都是"草稿 + 前端确认 + token 一次性消费"，MCP 侧不暴露任何写工具 |
| 缓存 | Cache-Aside + 空值缓存 + 互斥锁重建 + Bitmap 布隆 + ZSet 热点延长 TTL |
| 权限 | JWT + `AuthInterceptor` 每请求回查 DB 校验账号状态，`RequireRole` 注解 + Service 层归属校验 |

**这些设计是项目真正的价值所在**，优化不应推翻它们，而应围绕"读路径放大""无界查询""失败语义"三类问题做收敛。

---

## 三、问题总览

按"会不会在真实场景下出错/变慢"排序，不按代码美观排序。

| # | 等级 | 位置 | 问题 | 影响面 |
| --- | --- | --- | --- | --- |
| P0-1 | 严重 | `PaymentService.java:76`、`PaymentReplayGuard.java:24` | nonce 在业务校验前占用，业务失败后同一 nonce 重试永久 409 | 支付回调可靠性 |
| P0-2 | 严重 | `OrderService.java:88` | 确认收货用整实体 `updateById`，无状态条件 | 状态回退/并发覆盖 |
| P0-3 | 严重 | `ProductService.java:51-52` | 商品保存双写库存且无事务 | 库存与商品表不一致 |
| P0-4 | 严重 | `AgentCheckoutService.java:129` | 先删 token 再校验，失败后草稿已销毁 | AI 下单体验与重试 |
| P0-5 | 严重 | 工作区根目录 | 无版本控制（无 `.git`），`dist`/`node_modules`/`target` 混存 | 交付与回滚 |
| P1-1 | 高 | `SearchAgent.java:101-110` | 每次 AI 导购 8 次评价聚合查询（批量方法已存在却未用） | AI 响应耗时 |
| P1-2 | 高 | `AdminService.java:29-35` | dashboard 把全量用户/商品/订单读进内存再统计 | 数据增长后 OOM/超时 |
| P1-3 | 高 | `AdminService:37,40,42`、`OrderService:85`、`TradeOrderMapper:selectBySeller` | 列表接口全部无分页、无上限 | 后台与订单页随数据退化 |
| P1-4 | 高 | `ProductCacheService.java:44,51,215` | 每次详情读都 ZINCRBY；布隆判定 4 次 RTT | 详情页写放大 |
| P1-5 | 高 | `ProductCacheService.java:83` | 互斥锁等待用 `Thread.sleep(50)×20` 阻塞 Web 线程 | 缓存击穿时线程池打满 |
| P1-6 | 高 | `ProductCacheService.java:104-121,135-139` | 预热删共享布隆 key，逐位 `setBit`（3N 次 RTT） | 启动慢、多实例互踩 |
| P1-7 | 高 | `frontend/dist`、`vite.config.ts`、`router/index.ts` | 单 chunk 1.24MB JS + 440KB CSS，全量 Element Plus，路由全静态导入 | 首屏 |
| P1-8 | 中高 | `AuthInterceptor.java:28`、`FootprintService.java:111` | 每请求查一次 user，AI 链路再查一次 | DB QPS |
| P1-9 | 中 | `AiConversationService.java:58-63,112-116` | 会话写入 3 条命令 3 RTT，归属校验最多 3 RTT | AI 每轮固定开销 |
| P1-10 | 中 | `NlQueryParser.java:596-597`、`:562` | 取品牌时拉全表在售商品；刷新失败仍记 TTL | 词典刷新成本/时效 |
| P2-1 | 中低 | `AiShoppingService.java:223,213` | 每次请求读提示词文件、每次请求新建 `AiServices` | 单请求固定开销 |
| P2-2 | 中低 | `AiAgentToolService.java:248` vs `AiShoppingService.java:31` | 品类词表硬编码两份 | 维护一致性 |
| P2-3 | 中低 | 全部 Controller | 一律 HTTP 200 + body code，前端 401 分支为死代码 | 网关/监控/缓存语义 |
| P2-4 | 中低 | `pom.xml`、`application-prod.yml` | 无 Actuator/指标、无连接池与优雅停机配置、traceId 不贯穿 | 可观测性 |
| P2-5 | 低 | `OrderService`、`AdminService`、`ProductService` | 多条语句压成单行，方法职责过密 | 可读性 |

---

## 四、P0：会真实出错的部分

### P0-1　支付回调的 nonce 与失败语义混在一起

证据：

```java
// PaymentService.java:72-84
public void callback(PaymentRequests.Callback request, String signature) {
    ...
    replayGuard.consume(request.nonce().trim(), toleranceSeconds * 2);  // 先占位
    if (!"SUCCESS".equalsIgnoreCase(request.status())) return;
    try {
        complete(requireOrder(request.orderNo()), request.paymentNo(), request.amount(), payload);
    } catch (BusinessException exception) {
        auditService.recordFailure(...);
        throw exception;   // nonce 已经被占用，不会释放
    }
}
```

`complete()` 里有可重试的失败分支，例如 `:133` 的 `payIfPending != 1 → "订单状态已变化，请刷新后重试"`。
一旦走到这里，nonce 已被 `SET NX` 占位且 TTL 为 `2×时间窗`（默认 600s）。渠道按标准策略重投同一报文时，`PaymentReplayGuard.java:25` 会抛 `409 支付回调重复提交`——**渠道把"业务暂时失败"读成了"重复投递"，600 秒内该笔回调再也进不来**。

同时，"业务失败"和"重放"共用 409，运维无法从状态码区分该告警还是该忽略。

建议：

1. `complete()` 内区分永久失败（金额不符、流水被他单占用）与可重试失败（状态竞态），后者返回可重试语义；
2. 业务失败时释放 nonce（`DEL` 该 key），只有"重复投递"才保留 409；
3. 顺序改为"先做只读校验，再占 nonce，再写库"，把占位窗口压到最后一步。

```java
// 思路示意，不是最终代码
String nonceKey = replayGuard.reserve(nonce, ttl);        // 返回 key，失败抛 409
try {
    complete(...);                                        // 成功即提交
} catch (BusinessException e) {
    if (e.isRetryable()) replayGuard.release(nonceKey);    // 释放，允许渠道重投
    throw e;
}
```

验收：构造"回调到达时订单已被超时关闭"的场景，同 nonce 重投应得到可重试结果，而不是 409。

### P0-2　确认收货丢掉并发保护

```java
// OrderService.java:88（单行压缩，实际包含 5 条语句）
@Transactional public void confirm(Long userId, Long id) {
    OrderView view = detail(userId, id);
    if (!"SHIPPED".equals(view.order().getStatus())) throw new BusinessException("当前订单不可确认收货");
    view.order().setStatus("COMPLETED");
    view.order().setCompletedAt(LocalDateTime.now());
    orderMapper.updateById(view.order());   // ← 按主键整行覆盖，无状态条件
}
```

`cancel` 和 `closeExpired` 都用 `cancelIfPending` 做条件更新，唯独 `confirm` 是"先读后写整行"。
两个并发请求都能通过 `if` 检查；更严重的是 `updateById` 会写入实体上读到的**全部非空字段**，如果同一订单有退款/售后流程在更新字段，这里会把旧快照写回去（lost update）。

建议：按项目既有风格补一条条件更新 SQL：

```java
@Update("UPDATE trade_order SET status='COMPLETED', completed_at=#{completedAt} "
      + "WHERE id=#{orderId} AND status='SHIPPED'")
int completeIfShipped(@Param("orderId") Long orderId, @Param("completedAt") LocalDateTime completedAt);
```

返回 0 时抛"订单状态已变化"，与 `cancel` 保持同一套写法。

### P0-3　商品保存把库存写了两处，而且没有事务

```java
// ProductService.java:51-52
public Product save(...) {                                  // ← 没有 @Transactional
    ...
    product.setStock(request.stock());                      // 写 product.stock
    if (product.getId() == null) productMapper.insert(product); else productMapper.updateById(product);
    stockService.setStock(product.getId(), request.stock()); // 又写 product_stock，并反向投影 product.stock
    ...
}
```

这与 `StockService` 类注释"库存的唯一入口，product.stock 是读模型"直接矛盾：
`product.setStock(...)` 先写了一次非权威值，`setStock` 再投影一次；中间任何一步失败（比如库存表 upsert 抛错），`product.stock` 已经落库，而 `product_stock` 没变，两个数字开始不一致，且后续 `project()` 只在扣减/回补时触发，不一致会一直保留到下次库存变动。

建议：

```java
@Transactional
public Product save(...) {
    ... // 不再 setStock
    if (product.getId() == null) productMapper.insert(product); else productMapper.updateById(product);
    stockService.setStock(product.getId(), request.stock());   // 唯一写入点
}
```

顺带：新建商品时 `product.stock` 由 `setStock → project` 补上，无需在实体上预置。

### P0-4　AI 下单草稿先销毁再校验

```java
// AgentCheckoutService.java:127-146
Draft draft = read(key);
if (!Boolean.TRUE.equals(redisTemplate.delete(key))) throw new BusinessException(409, "操作已被执行");
...
if (total.compareTo(draft.originalAmount()) != 0) throw new BusinessException(409, "商品价格已变动，请重新确认订单");
```

注释写的是"抢占删除：并发的第二次确认拿到 false"——防重复下单的目的达到了，但**价格变动、券失效、地址失效这几种"用户需要重新确认"的场景，草稿也一起没了**。
用户看到"价格已变动，请重新确认"，却没有任何可确认的东西，只能把整句话再说一遍让 Agent 重新生成草稿。

建议：把删除拆成"标记消费 + 成功后删除"两段——用 `SET XX` 改成一个 `consumed` 状态（或 `RENAME` 到 pending key），校验通过后删，失败时保留草稿并返回可展示的差异。防重复仍由"状态只翻一次"保证。

### P0-5　没有版本控制

工作区根目录没有 `.git`，`git status` 返回 `fatal: not a git repository`；同时 `target/`、`frontend/node_modules/`、`frontend/dist/` 都在工作目录内，且没有 `.gitignore`。

这不算代码问题，但它是**优化分析无法安全落地**的前提：任何重构都没有回滚依据，也无法做 `git diff` 复核。建议第一步就补上：

```bash
git init && printf 'target/\nnode_modules/\ndist/\n.idea/\n*.log\n' > .gitignore && git add -A && git commit -m "chore: 建立基线"
```

---

## 五、P1：性能与容量

### P1-1　AI 导购存在 8 次评价聚合查询（最值得先改的一条）

```java
// SearchAgent.java:101-110
for (Product product : products.stream().limit(EVAL_LIMIT).toList()) {   // EVAL_LIMIT = 8
    ReviewViews.Summary summary = summary(product.getId());              // 每次 1 条 SQL
```

`summary()` → `ReviewService.summary()`（`ReviewService.java:203`）→ `reviewMapper.countByRating(productId)`，`GROUP BY rating`，单商品一条。
所以一次 AI 导购请求固定最多 8 条聚合 SQL，而这 8 条查的是同一张表、同一批商品。

项目里**已经有批量方法**，`ProductService.fillRating` 就在用：

```java
// ProductReviewMapper.java:24-28
List<ProductRating> ratingOf(@Param("ids") List<Long> ids);   // GROUP BY product_id，一次查完
```

改法：在 `SearchAgent` 里一次性 `ratingOf(candidateIds)` 建索引 Map，循环内只做 `map.get(id)`。
需要保留 `summary()` 的星级分布时，再单独为"详情页"保留逐条版本——列表/推荐场景只需要均值和条数。

收益：AI 导购每次请求少 7 条 SQL（8 → 1）。这是当前 AI 链路上单点可省最多的一段。

### P1-2　管理端 dashboard 把全表读进内存

```java
// AdminService.java:29-35
public DashboardStats dashboard() {
    List<User> users = userMapper.selectList(null);          // 全表
    List<Product> products = productMapper.selectList(null); // 全表
    List<TradeOrder> orders = orderMapper.selectList(null);  // 全表
    BigDecimal received = orders.stream()...reduce(...);     // 在 JVM 里 SUM
```

三个无 WHERE 的 `selectList(null)`，再在 Java 里 `size()` / `filter()` / `reduce()`。当前演示数据量下看不出问题，数据量上万后就是"点一下后台首页，拉走三张表"。

改法（一条 SQL 一项，全部下推）：

```java
@Select("SELECT COUNT(*) FROM sys_user") long countUsers();
@Select("SELECT COUNT(*) FROM sys_user WHERE role='SELLER'") long countSellers();
@Select("SELECT COUNT(*) FROM product") long countProducts();
@Select("SELECT COUNT(*) FROM trade_order") long countOrders();
@Select("SELECT COALESCE(SUM(total_amount),0) FROM trade_order WHERE payment_status='PAID'") BigDecimal sumPaid();
```

内存占用从 O(行数) 降到 O(1)，也顺带解决了 `password` 等字段被读进堆的问题。

### P1-3　一批列表接口没有分页也没有上限

| 位置 | 现状 |
| --- | --- |
| `OrderService.java:85` `list()` | 用户全部订单，`GET /api/orders`（`OrderController.java:25`）无分页参数 |
| `AdminService.java:37` `users()` | 全站用户 |
| `AdminService.java:40` `products()` | 全站商品 |
| `AdminService.java:42` `orders()` | 全站订单 |
| `TradeOrderMapper.selectBySeller` | `SELECT DISTINCT o.*` + 两次 JOIN，无 LIMIT |

前端 `Orders.vue` 拉全量订单后在前端按状态分组，`RoleDashboard.vue` 同理。
`ProductService.page` 已经做了 `Math.min(size, 100)` 的上限处理，说明项目里已有正确范式，只是没推广到这几处。

建议：统一收敛到 `PageResult<T>` + `page/size`（默认 20，上限 100），`selectBySeller` 至少加 `LIMIT`，前端改成分页或"加载更多"。

### P1-4　商品详情读路径的写放大

```java
// ProductCacheService.java
if (!isPotentiallyExisting(productId)) return null;   // :44 → 1 次 GET + 3 次 GETBIT
...
recordHit(productId);                                  // :51 :71 :88 :100 → 每次命中都 ZINCRBY
```

两个独立问题：

1. **读请求带写**：`recordHit` 在缓存命中时也执行 `ZINCRBY mall:product:hot`（`:217`），并且每满 100 次触发一次 `ZREMRANGEBYRANK`。商品详情是全站最高频的读接口，等于每个 GET 配一次写。
2. **布隆判定 4 次 RTT**：`isPotentiallyExisting` 先 `GET initialized`，再 3 次 `GETBIT`。这三个位可以用 `BITFIELD` 一条命令取回，或整段放进一次 Lua/pipeline。

建议：

- 热点统计改采样（如 1/50 概率计数）或异步批量累加，`score` 阈值按采样率等比放大；
- 布隆判定用 `BITFIELD key GET u1 off1 GET u1 off2 GET u1 off3`，4 RTT → 2 RTT（含 initialized 判定可合并为 1 次 Lua）。

### P1-5　互斥锁等待阻塞 Web 线程

```java
// ProductCacheService.java:81-97
for (int attempt = 0; attempt < 20; attempt++) {
    Thread.sleep(50);       // 最多阻塞 1 秒
    ...
}
```

缓存击穿时，等待线程会在 Tomcat 工作线程里原地睡眠。并发一高，线程池被"什么都没干的线程"占满，故障从"某个商品慢"扩散成"整个站点无响应"——这是缓存互斥锁最典型的反模式。

建议：先短暂自旋读 1–2 次（覆盖"别人马上就写好"的绝大多数情况），仍为空就直接 `loader.get()` 回源（此时已有空值缓存托底，数据库不会被打穿），绝不 sleep。或者改用 `CompletableFuture` 合并同 key 并发请求。

### P1-6　布隆预热：删共享 key + 3N 次往返

```java
// ProductCacheService.java:104-121
redisTemplate.delete(BLOOM_INITIALIZED_KEY);
redisTemplate.delete(BLOOM_KEY);              // ← 删的是所有实例共享的 key
redisTemplate.opsForValue().setBit(BLOOM_KEY, 0, false);
for (Product product : products) addToBloomUnsafe(product.getId());   // 每件 3 次 setBit
redisTemplate.opsForValue().set(BLOOM_INITIALIZED_KEY, "1");
```

两个问题：

1. 单机 N 件商品 = 3N 次串行 `SETBIT`。1 万件商品就是 3 万次往返，启动阶段同步阻塞；`ProductService.warmUpDetails` 紧接着还要逐件 `warmUp`（又 N 次 `SET`）。
2. 多实例部署时，任一实例重启都会把共享布隆**先删掉**再重建。若两个实例几乎同时启动：A 已写入一部分位后，B 执行 `delete(BLOOM_KEY)` 会把 A 已写的位清掉，随后 A 收尾写入 `initialized="1"`——滤波器里缺少一部分商品位，而 `isPotentiallyExisting` 又已开始生效（`:183-184`），**存在的商品会被判成"不存在"直接返回 404**。这是这套布隆实现里唯一会造成用户可见错误的分支，单实例下不会触发。
   （另一处是删除到重建完成之间的窗口：此刻 `initialized` 缺失，`isPotentiallyExisting` 直接放行，只损失过滤效果、不产生误判。)

建议：

- 用 `BITFIELD` 或 Lua 批量写入（一次命令写多件商品的多个位），或直接改用 Redis 侧 `BF.RESERVE`（若有 RedisBloom 模块）；
- 预热时写入**新 key + 版本后缀**（如 `mall:bloom:product:v2`），建完再 `RENAME` 覆盖，避免删除窗口；重建也改成"判断而非无条件删"。

### P1-7　前端首屏 1.24MB 单包

证据：`frontend/dist/assets/index-DgWTxR4w.js` = 1,236,360 字节，CSS 440,056 字节，`index.html` 只引这一个 JS，无 chunk 拆分。

成因有三处，都能核实：

```ts
// main.ts:3-4
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'     // 全量引入 JS + 全量 CSS
```
```ts
// router/index.ts:2-9
import Home from '../views/Home.vue'      // 8 个页面全部静态导入
import Login from '../views/Login.vue'
...
```
```ts
// vite.config.ts
export default defineConfig({ plugins: [vue()], server: {...} })   // 无 build 配置
```

改法（按收益排序）：

1. 路由改懒加载：`component: () => import('../views/RoleDashboard.vue')`，8 个页面变成 8 个 chunk，首屏只带 Home + Login；
2. Element Plus 按需引入（`unplugin-vue-components` + `ElementPlusResolver`），CSS 从 440KB 降到实际用到的组件的量级；
3. `build.rollupOptions.manualChunks` 把 `element-plus`、`vue` 拆成独立 vendor chunk，利用长效缓存；
4. 后端开启响应压缩（`server.compression.enabled=true`，当前 `application.yml` 与 `application-prod.yml` 都没有配置）。

预期（推测，未实测）：首屏 JS 可降到 300–400KB 区间，CSS 降到 100KB 以内。需要在改完后重新 `npm run build` 对比 dist 体积确认。

### P1-8　每个请求查一次用户表

```java
// AuthInterceptor.java:28-29
User current = userMapper.selectById(parsed.id());
if (current == null || current.getStatus() == null || current.getStatus() != 1) throw new BusinessException(401, ...);
```

"角色以数据库为准、停用账号旧令牌立即失效"是很好的安全取舍，但代价是**每个带令牌的请求一次主键查询**，且 AI 链路里 `FootprintService.personalizationEnabled`（`:111`）会再查一次同一个用户。一次 AI 请求 = 2 次 user 查询。

建议：加一层 30–60 秒的 Redis 用户状态缓存（key 含角色与状态），并在"改角色 / 停用账号"处主动 `DEL`——`AdminService.updateRole`（`:38`）与 `updateStatus`（`:39`）是仅有的两个修改既有账号身份/状态的写入点（`UserService:43` 只在注册时给新账号定角色），改造成本很低。这样既保留"停用即时生效"（主动失效），又去掉绝大部分重复查询。

### P1-9　AI 会话的 Redis 往返

```java
// AiConversationService.java:112-116
redisTemplate.opsForList().rightPushAll(key, entries);   // 1
redisTemplate.opsForList().trim(key, -maxTurns * 2, -1); // 2
redisTemplate.expire(key, TTL);                          // 3
```

`begin()`（`:58-63`）在会话已存在时是 `SETNX` + `GET` + `EXPIRE` 三条。

两者都能合成一次：`push` 用 `MULTI/PIPELINE` 或一段 Lua（`RPUSH` + `LTRIM` + `EXPIRE`），`begin` 用 Lua（`EXISTS`→比对→`EXPIRE`→返回状态）。每次 AI 请求省 2–3 次 RTT，在 AI 总耗时里占比不大，但它是纯固定成本，改动风险很低。

### P1-10　搜索词典刷新的两个小坑

```java
// NlQueryParser.java:595-602
List<Product> products = productMapper.selectList(new LambdaQueryWrapper<Product>()
        .select(Product::getBrand).eq(Product::getStatus, 1));   // 拉全表，只为去重品牌
```

1. 为得到品牌集合把**所有在售商品的 brand 列**拉回 JVM。应改为 `SELECT DISTINCT brand FROM product WHERE status = 1`（一次往返、结果只含品牌）。
2. `catalog()`（`:551-565`）在 `refreshCatalog()` 抛异常后，仍然执行 `catalogLoadedAt = now`。这意味着一次 DB 抖动会让词典在整个 TTL 内不重试；若失败发生在首次加载，`catalog` 为空，自然语言搜索会退化成纯关键词，且持续一个 TTL。建议失败时不更新 `catalogLoadedAt`（或设一个短的重试退避）。

---

## 六、P2：可维护性与契约

### P2-1　AI 服务里的每请求固定开销

```java
// AiShoppingService.java:223
String template = promptResource.getContentAsString(StandardCharsets.UTF_8);   // 每次请求读 classpath
```

同一个类里 `comparePrompt`/`servicePrompt` 是构造时读一次（`:87-88`），主提示词却每次请求重新读盘。统一成构造时读入字段即可。

```java
// AiShoppingService.java:213
ShoppingAgent agent = AiServices.builder(ShoppingAgent.class)...build();   // 每请求新建
```

`AiServices.builder(...).build()` 每次请求都会产出一个新的 Agent 代理实例（推测：LangChain4j 内部会重建方法映射与工具描述，具体开销本次未做基准测量）。工具实例绑定当前用户、不能直接复用单例，但可以把"与用户无关"的部分（`chatLanguageModel`、`systemMessageProvider` 之外的构建参数）抽出来，或按 userId 做有界缓存 + 短 TTL。收益有限，属"顺手能做"的一类。

### P2-2　品类词表硬编码两份

```java
// AiShoppingService.java:30-31
/** 与 AiAgentToolService 的品类词保持同一口径 */
private static final List<String> CATEGORY_WORDS = List.of("耳机", "降噪", ...);

// AiAgentToolService.java:248
return List.of("耳机", "降噪", "续航", "灯", "咖啡", "针织", "衣", "背包", "包", "手写板")...
```

注释自己承认了这份重复。两处一旦不同步，就会出现"能检索到但下单时定位不到商品"这类难查的问题。建议抽成共享常量，或直接从 `product_category` 表（`NlCatalog` 已经在读）生成——项目里已经有这张表和对应的缓存快照。

### P2-3　所有响应都是 HTTP 200

`GlobalExceptionHandler` 全部返回 `Result.failure(code, msg)`，全项目搜不到 `ResponseEntity` / `HttpStatus`：

```java
@ExceptionHandler(BusinessException.class)
public Result<Void> handleBusiness(BusinessException e) { return Result.failure(e.getCode(), e.getMessage()); }
```

后果：

- 前端 `http.ts:20` 的 `if (error.response?.status === 401)` 是**死代码**，真正生效的是 `:11` 的 body 判断；
- Nginx/网关/APM 无法按状态码统计 4xx/5xx，告警只能靠日志正则；
- 浏览器与 CDN 无法对错误响应做正确的缓存与重试语义。

这是"改起来有连带成本"的契约问题（前端全部依赖 body.code），不建议在优化阶段匆忙改，但应记入 P2 待办：至少在异常处理器里同步设置 `response.setStatus()`，body 格式保持不变，前端零改动，监控立刻可用。

### P2-4　可观测性与运行配置缺口

- `pom.xml` 无 `spring-boot-starter-actuator`，`HealthController` 是自建的空壳；
- 无 Micrometer/Prometheus，商品详情命中率、回源量、锁等待、AI 响应耗时这些 README 里提到的指标，代码里没有任何埋点；
- `GlobalExceptionHandler` 生成了 `traceId`（`:46`）但只写进日志和响应体，未进 MDC，跨服务/跨日志无法串联；
- `application-prod.yml` 没有 `spring.datasource.hikari`（默认 10 连接）、没有 `server.shutdown: graceful`、没有 Tomcat 线程上限配置。

最低成本三件事：加 actuator + `management.endpoints.web.exposure.include=health,metrics`；`Result`/异常处理器里把 traceId 塞进 MDC；`application-prod.yml` 显式写死连接池与优雅停机。

### P2-5　压缩单行代码

`OrderService.java:85-90`、`AdminService.java:29-42`、`ProductService.java:27-56` 都把多条语句压在一行。实测最长行是 `AfterSaleService.java:22` 的构造器（1109 字符），其次是 `OrderService.java:40`（717 字符）。功能正确，但：

- `confirm` 的并发问题（P0-2）就是在这种密度下不容易被看出来的；
- `AdminService.dashboard()` 的"全表 `selectList(null)`"也藏在同一行的构造函数下面。

建议只对**被修改的文件**顺手展开，不做全量格式化（避免产生无意义的 diff）。

---

## 七、与既有文档的关系

`CLAUDE.md` 已经列了一批技术债，本次核实后需要区分三类：

| 结论 | 状态 |
| --- | --- |
| `LIKE '%kw%'` 无索引、分类条件未下推 | 文档已记，**仍然存在**（`SearchAgent.java:131-143`、`AiAgentToolService.java:91-101`） |
| 互斥锁 `Thread.sleep` 阻塞 | 文档已记，**仍然存在**（`ProductCacheService.java:83`） |
| 订单超时任务多实例重复扫描 | 文档已记，**仍然存在**（`OrderTimeoutService` 单实例逐单处理，100 条/轮） |
| 接口返回实体、缺 DTO | 文档已记，商品详情仍返回实体（`ProductService.detail:36`） |
| 支付回调 nonce 语义、`confirm` 状态条件、商品保存双写 | **文档未记，本次新增** |
| AI 导购 8 次评价聚合、dashboard 全表加载、列表无分页、前端单包 | **文档未记，本次新增（有量化证据）** |

另外，README 声明"`mvn test` 185 例"在本轮**已复验通过**；三个 Python 巡检脚本（`e2e_check.py`、`concurrency_check.py`、`mcp_check.py`）涉及运行中的 MySQL/Redis/MCP 进程，本轮未执行，不做背书。另注意 README 对 `e2e_check.py` 的用例数在第 7 行写 242、第 72 行写 241，两处不一致，建议顺手统一。

---

## 八、建议实施顺序

按"风险 × 收益"排，每一步都能独立验证：

**第 1 步（半天，零风险）**：`git init` + `.gitignore` + 首次提交。后续所有改动才有回滚依据。

**第 2 步（1 天，收益最大）**：修 P0-2、P0-3 两条正确性问题 + P1-1 批量评价查询。
验收：为 `confirm` 补一条"两次并发确认只有一次成功"的单测；为 `save` 补一条"库存表写失败时商品不落库"的单测；AI 导购路径用 Mockito 断言只调用一次 `ratingOf`。
这三处改动都在既有测试覆盖范围内，`mvn test` 应保持 185 例全绿。

**第 3 步（1 天）**：P1-2、P1-3 管理端与列表的分页/聚合下推。
验收：`AdminService.dashboard()` 当前是 4 条查询（3 条全表 `selectList` + 1 条 `sumApprovedRefund`），改后应为 5 条纯聚合、内存占用与行数无关；列表接口返回结构改为 `PageResult` 后同步前端。

**第 4 步（1–2 天）**：P0-1 支付回调失败语义 + P0-4 草稿保留。
验收：构造"订单已超时关闭后回调到达"和"确认时价格变动"两个场景，前者应可重试、后者草稿仍可用。

**第 5 步（1 天）**：P1-7 前端构建优化。
验收：`npm run build` 后 dist 单文件从 1.24MB 降到目标区间，页面功能无回归（路由懒加载对 `App.vue` 里的全局导航无影响）。

**第 6 步（持续）**：P1-4/5/6 缓存治理、P1-8/9 RTT 收敛、P2 各项。
这一层建议先补指标（P2-4）再动手，否则"优化有没有效果"只能靠感觉。

---

## 九、一句话总结

这个项目的**交易正确性与 AI 可信执行**做得比一般课程设计扎实得多（条件扣减、业务幂等键、签名规范化、事实校验、两段式写闸门），真正的欠账集中在三处：
**读路径没有为"数据量变大"做准备**（全表统计、无分页、单包 1.24MB）、
**失败路径的语义不够细**（nonce 与业务失败混用、状态更新缺条件、草稿过早销毁）、
**没有度量和版本控制**（无 actuator、无 git），导致所有优化都无法被证明有效。

先补第 1、2 步，收益最直接，风险最低。

---

## 十、实施记录（2026-11-24）

### 已改动

| 项 | 改动 | 文件 |
| --- | --- | --- |
| P0-1 | 失败通知（`status≠SUCCESS`）提前返回、不再占用 nonce；`consume` 移到会写状态的请求内；业务失败时 `release` 归还 nonce，渠道可用同一报文重投 | `PaymentService`、`PaymentReplayGuard` |
| P0-2 | 新增 `completeIfShipped`（`WHERE status='SHIPPED'`），确认收货改为条件更新，不再整行回写 | `TradeOrderMapper`、`OrderService` |
| P0-3 | `save` 加 `@Transactional`；不再把库存写进 `product` 表，只在 `product_stock` 写一次并投影；响应对象回填库存 | `ProductService` |
| P0-4 | 确认前先做校验，只有"价格/优惠变动"（409）才把草稿写回，地址失效/商品下架仍按过期处理 | `AgentCheckoutService` |
| P1-1 | 评价口碑改为 `ratingOf(ids)` 一次批量查；`SearchAgent` 直接依赖 `ProductReviewMapper`，去掉对 `ReviewService.summary` 的逐条调用 | `SearchAgent` |
| P1-2 | dashboard 改为 `COUNT(*)`/`SUM()` 聚合，不再 `selectList(null)` 拉三张全表 | `AdminService`、`UserMapper`、`ProductMapper`、`TradeOrderMapper` |
| P1-4 | 布隆判定合并为一次 Lua（`GET initialized` + 3 次 `GETBIT` → 1 次调用） | `ProductCacheService` |
| P1-5 | 锁等待从 20×50ms（1 秒）压到 5×10ms（50ms 上限），超过上限直接回源 | `ProductCacheService` |
| P1-6 | 预热不再删除共享布隆 key，位写入合并为一次 `executePipelined` | `ProductCacheService` |
| P1-7 | 路由改懒加载；vendor 分包；Element Plus 改按需注册（保留全量 CSS，避免 JS API 漏样式）；后端开启响应压缩与 prod 优雅停机 | `router/index.ts`、`vite.config.ts`、`main.ts`、`package.json`、两份 yml |
| P1-10 | 品牌词典改 `SELECT DISTINCT brand`；刷新失败只退避 5 秒，不占满一个 TTL | `NlQueryParser`、`ProductMapper` |
| P2-1 | 主提示词改为启动时读入，不再每次对话读 classpath | `AiShoppingService` |
| P2-2 | 品类词表合并为 `AiAgentToolService.CATEGORY_WORDS` 一份 | `AiAgentToolService`、`AiShoppingService` |

### 验证

- `mvn -o test`：**189 例通过**（原 185 例 + 新增 4 例：nonce 失败归还、失败通知不占 nonce、价格变动后草稿仍可重试、商品下架后草稿作废）
- `SearchAgent` 新增断言：一次检索只调用 1 次 `ratingOf`（原来是候选数条 `countByRating`）
- `npm run build` 通过（含 `vue-tsc`），产物变化：

| 指标 | 改动前 | 改动后 |
| --- | --- | --- |
| 首屏 JS（未压缩） | 1,236,360 B 单文件 | 184,149 B 入口 + 156,505 B vendor = **340,654 B** |
| 首屏 JS（gzip） | 约 380 kB（单包推算） | 65.3 kB + 60.1 kB = **125.4 kB** |
| 首屏 CSS | 440,056 B | 379,828 B（gzip 52.2 kB） |
| 路由/页面 chunk | 无 | 8 个页面各自成块，`RoleDashboard` 只有进工作台才加载 |

未做浏览器端验证：环境无 Playwright 浏览器依赖，未跑真实页面交互。组件是否漏注册用产物静态核对替代——
17 个 `<el-*>` 标签对应的 `ElSwitch`/`ElDatePicker`/`ElRate`/`ElInputNumber`/`ElDropdownMenu` 等组件名，
以及 `ElLoading`（`v-loading` 指令）与 `ElMessage` 均已进入产物。

### 未做项与原因

| 项 | 原因 |
| --- | --- |
| P0-5 版本控制 | 属于工作区决策（是否用 git、提交范围），不在代码改动范围内 |
| P1-3 列表分页 | 需要同时改 `PageResult` 返回结构 + `Orders.vue`/`RoleDashboard.vue` 的取值与分页 UI，属前后端契约变更，无浏览器环境无法核对交互，建议单独一轮做 |
| P1-8 用户状态缓存 | 与 README/CLAUDE.md 承诺的"停用账号旧令牌立即失效"冲突：加缓存后存在最长 TTL 的窗口期，是否接受是产品决策，未擅自改 |
| P1-9 会话 Redis 合并 | `push`/`begin` 各 3 条命令合并为 Lua 只能省 2–3 次往返，相对模型调用耗时可忽略，改动会牵动会话并发语义与既有测试，收益不匹配风险 |
| P2-3 统一 HTTP 状态码 | 前端全部依赖 body `code`，属契约级改动，需前后端同步 |
| P2-4 Actuator/指标 | 新增依赖需联网拉包，且会引入监控端点暴露面，需单独确认 |

### 仍然存在的已知限制

- `LIKE '%kw%'` 检索依旧无法走索引（`idx_product_search` 只覆盖 `status/category_id/price`），商品量大后需迁全文检索；
- 商品详情每次命中仍有一次 `ZINCRBY`（精确热点排序的代价），未改采样；
- 订单超时关单仍是单实例、每轮 100 单逐单处理。
