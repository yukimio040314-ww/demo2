# 业务功能巡检与缺陷修复报告

巡检对象：`F:/1.codex test/ai mall-pro`（副本工程，母本 `ai mall` 未改动）
巡检时间：2026-11-06
巡检方式：启动真实后端 + MySQL + Redis，走接口级端到端与并发压测，不使用 mock 服务

## 一、巡检覆盖与结果

| 套件 | 内容 | 结果 |
| --- | --- | --- |
| `mvn -o test` | 52 个单元测试（支付、券、发票、NL 解析、审计链、生产配置） | 52/52 通过 |
| `python scripts/e2e_check.py` | 120 项接口巡检，13 个业务域 | 120/120 通过 |
| `python scripts/concurrency_check.py` | 8 项并发断言（库存、券库存、同用户限领） | 8/8 通过 |
| `npm run build` | 前端生产构建 | 通过（产物 1.2 MB，仅有 chunk 体积提示） |

巡检结束后数据库已回到运行前基线：5 用户 / 16 商品 / 2 订单 / 3 张券，无残留测试数据，
商品库存、销量、版本号与券领取量均按快照还原。

## 二、发现并修复的缺陷

### 1. 发票接口完全未鉴权（高危）

- 位置：`controller/InvoiceController.java`
- 现象：类上缺少 `@RequireRole`，`GET /api/invoices/mine` 未登录返回 200；
  `POST /api/invoices` 未登录可以进入服务层（用 `null` 用户去匹配订单）。
- 根因：其余控制器都在类级别声明了角色要求，唯独发票控制器只给管理端方法加了注解，
  买家侧两个方法漏配。
- 修复：补类级 `@RequireRole({"BUYER","SELLER","ADMIN"})`。
- 验证：未登录调用两个接口均返回 401。

### 2. 注销后立即重新登录被判为"登录已失效"（高危）

- 位置：`security/JwtUtil.java`
- 现象：`logout` 后马上 `login`，新 token 直接被拦截器拒绝。E2E 第一轮即复现。
- 根因：JWT 载荷只有 sub/username/role/iat(秒)/exp(秒)。同一秒内为同一用户签发两次，
  载荷完全相同 → 签名字符串完全相同；而黑名单按 token 摘要存储，旧 token 被拉黑等于新 token 被拉黑。
- 修复：签发时加入 `jti`（UUID），保证每次登录的 token 唯一。
- 验证：注销 → 立即重新登录 → 携带新 token 访问 `/api/orders` 返回 200。

### 3. 同一用户并发领券会误杀合法领取（中）

- 位置：`service/CouponService.java#claim`
- 现象：`perUserLimit=3` 的券，6 个并发请求只成功 1~2 次，其余报"请勿重复领取"。
- 根因：`claim_seq` 由"当前已领张数 + 1"算出，并发请求读到同一个值，撞
  `(coupon_id,user_id,claim_seq)` 唯一键后直接把事务判失败。
- 修复：把 `claim_seq` 改为"下一个可用序号"，撞键时重新取号重试（最多 6 次）；
  `claim_seq > perUserLimit` 即拒绝，防止重试绕过限领；事务隔离级别显式降到
  `READ_COMMITTED`，否则重试永远读到同一快照，第 2、3 张券依旧取号失败。
- 验证：限领 3 张、6 并发 → 恰好 3 次成功、实得 3 张；5 人抢 2 张 → 恰好 2 人成功、
  发放数等于总量，无超发。

### 4. 支付回调的流水查询可能直接抛异常 / 误判（中）

- 位置：`service/PaymentService.java#complete`
- 现象：`selectOne(order_no = ? OR payment_no = ?)` 在两行分别命中时，
  MyBatis-Plus 的 `selectOne` 会抛 `TooManyResultsException`，回调变成 500；
  另外"同一订单已支付、但渠道换了流水号"会被报成"支付流水已被其他订单使用"，语义错误。
- 修复：拆成按订单号、按流水号两次单行查询；先判"流水号属于其它订单"，再判幂等：
  同流水号重复回调直接返回成功，不同流水号明确返回"订单已支付成功，忽略重复支付流水"。
- 验证：新增单测 `rejectsSecondPaymentNoWhenOrderAlreadyPaid`、`rejectsPaymentNoOwnedByAnotherOrder`；
  回调链路 11 项断言（无签名/错签名/过期时间戳/金额不符/nonce 重放/同流水幂等/流水被占用）全部通过。

### 5. 模拟支付在生产环境仍可调用（高危）

- 位置：`controller/PaymentController.java`、`service/PaymentService.java`、`config/ProductionConfigGuard.java`
- 现象：`POST /api/payments/{orderNo}/mock` 会让买家免付款把订单置为已支付，prod profile 下同样可用。
- 修复：新增 `mall.payment.mock-enabled` 开关（默认 true，prod 默认 false）；
  关闭时返回 403；`ProductionConfigGuard` 在 prod 下检测到开关为 true 直接拒绝启动。
- 验证：单测 `refusesMockPayWhenDisabled`；`ProductionConfigGuardTest` 新增
  `prodProfileRejectsMockPaymentSwitch`。

### 6. 参数类异常被统一吞成 500（中）

- 位置：`common/GlobalExceptionHandler.java`
- 现象：缺少必填查询参数、路径参数类型错误、请求体 JSON 不合法、请求方法不支持、
  访问不存在的接口，全部返回 `code=500 服务器异常`，前端无法区分是"自己传错"还是"服务端崩了"。
- 修复：分别映射为 400（缺参/类型错/请求体错）、401（缺认证头）、405（方法不支持）、404（接口不存在）。
- 验证：E2E 中"缺少必填参数 400""路径参数类型错误 400""不支持的方法 405"均通过。

### 7. 售后与发票的金额口径错误（低）

- 位置：`service/AfterSaleService.java`、`service/InvoiceService.java`
- 现象：换货（EXCHANGE）也把订单全额写入 `after_sale.amount`；发票红冲只校验
  "存在已通过的售后单"，于是一笔换货也能作为红冲依据。
- 修复：换货金额记 0；红冲仅认 `REFUND` / `RETURN` 类型的已通过售后单。
- 验证：E2E"有退款记录后可红冲""红冲后状态 VOIDED"通过；换货单不再产生退款金额。

### 8. 管理端营收未扣减退款（低）

- 位置：`service/AdminService.java`、`mapper/AfterSaleMapper.java`
- 现象：`/api/admin/dashboard` 的营收 = 所有 `payment_status=PAID` 订单金额之和，退款后仍虚高。
- 修复：新增 `sumApprovedRefund()`，营收 = 实收 − 已通过退款（不低于 0）。
- 验证：E2E 总览统计接口正常，退款单不再计入营收。

### 9. 其余一致性修正（低）

- `ProductService#page`：`size` 超过 100 时原来回落到 10，与 NL 搜索的 50 上限策略不一致，
  改为截断到 100。
- `AiShoppingService#chat`：`conversationId` 原来被 `@NotBlank` 强制要求，调用方必须先凭空造一个
  ID；改为可选，未传时服务端生成 UUID 并在响应中返回。

## 三、复现与回归方式

```bash
# 1. 启动依赖与后端（默认 profile 允许模拟支付）
SERVER_PORT=8084 MYSQL_PASSWORD=root AI_ENABLED=false \
PAYMENT_CALLBACK_SECRET=e2e-callback-secret \
java -jar target/llm-agent-smart-mall-0.0.1-SNAPSHOT.jar

# 2. 单元测试
mvn -o test

# 3. 接口巡检（自动建测试用户并在结束时清理）
python scripts/e2e_check.py

# 4. 并发巡检（自建商品/券，结束时清理）
python scripts/concurrency_check.py
```

说明：`scripts/e2e_check.py` 需要 `PAYMENT_CALLBACK_SECRET` 与后端一致，否则回调用例会因
"支付回调未启用（503）"失败；脚本默认使用 `e2e-callback-secret`。

## 四、仍未覆盖的部分

- RocketMQ 事务消息与补偿链路：本地默认 `ROCKETMQ_ENABLED=false`，未在本次巡检中开启。
- 真实大模型链路：本地未配置 `DEEPSEEK_API_KEY`，AI 导购只验证了降级兜底与推荐接口。
- 支付渠道真实对账：目前只有 HMAC 回调与模拟支付两条路径。
