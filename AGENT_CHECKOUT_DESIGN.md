# Agent 一键下单设计（对话内完成购物流程）

## 1. 目标与现状

改造前，Agent 只能把商品"加入购物车"（`ADD_TO_CART` 草稿），用户仍需自己完成：

```
AI 推荐 → 加入购物车 → 打开购物车 → 勾选商品 → 选地址 → 选优惠券 → 提交订单 → 支付
```

其中地址、券、金额计算、下单、支付这五步完全脱离对话，AI 的价值止步于"挑"。本次改造把这条链路收进 Agent：

```
用户一句话 → 意图识别 CHECKOUT → 服务端快照商品/地址/券/金额 → 订单确认卡 → 一次点击 → 订单创建（可选同时支付）
```

"一键"指用户只发一句话、只点一次确认；不是让模型绕过确认直接扣款。

## 2. 设计原则

| 原则 | 落地方式 |
| --- | --- |
| 模型没有写权限 | 工具只能生成草稿，返回一次性 token；真正的写操作在 `confirm` 中由服务端执行 |
| 金额只有服务端口径 | 模型可传的只有 `productId`、`quantity`、`addressId`、`useBestCoupon`、`payNow`；单价、优惠、应付全部由服务端计算并快照 |
| 确认即承诺，价格变动即拒绝 | 确认时重新计算商品合计与券优惠，与草稿不一致返回 409，不做"按新价静默下单" |
| 一次消费 | 草稿存 Redis（`mall:agent:checkout:{userId}:{token}`，10 分钟），确认用 `DELETE` 抢占，重复确认返回 409 |
| 支付不破坏订单 | 支付失败不回滚已创建订单，响应中说明"订单已创建，支付未完成"，用户可去订单页支付 |
| 降级不降能力 | 模型关闭或异常时，规则兜底仍能识别"结算购物车/给某商品下单"，草稿与确认流程完全一致 |

## 3. 链路

```
┌──────────┐   ① 一句话：把降噪耳机下单 / 结算购物车
│  用户     │──────────────────────────────────────────────┐
└──────────┘                                              ▼
                                              ┌───────────────────────┐
                                              │ AiAgentToolService     │
                                              │ detectIntent=CHECKOUT  │
                                              │ 事实：地址/购物车/券/商品 │
                                              └───────────┬───────────┘
                                                          │ ② 受控事实
                                                          ▼
                                              ┌───────────────────────┐
                                              │ 模型 + LangChain 工具   │
                                              │ prepareCheckout        │
                                              │ prepareCartCheckout    │
                                              └───────────┬───────────┘
                                                          │ ③ 校验+快照
                                                          ▼
                                              ┌───────────────────────┐
                                              │ AgentCheckoutService   │
                                              │ Redis 草稿（10 分钟）   │
                                              └───────────┬───────────┘
                                                          │ ④ token + 卡片
                                                          ▼
┌──────────┐   ⑤ 确认下单 / 下单并支付（二选一）
│  用户     │──────────────────────────────────────────────┐
└──────────┘                                              ▼
                                              ┌───────────────────────┐
                                              │ confirm：消费 token     │
                                              │ 复核价格/库存/券/地址    │
                                              │ OrderService 创建订单    │
                                              │ （可选）PaymentService   │
                                              └───────────┬───────────┘
                                                          ▼
                                              订单号 / 支付状态 / 下一步提示
```

## 4. 数据契约

### 4.1 草稿（Redis，仅服务端可见）

```java
record Draft(
    String token, Long userId,                       // 归属与一次性凭证
    Long addressId, String receiver, String phone, String addressText,  // 地址快照
    List<Line> items,                                 // productId/name/quantity/price/amount/cartItemId
    BigDecimal originalAmount, BigDecimal discountAmount, BigDecimal payableAmount,
    Long userCouponId, String couponName,             // 自动选中的最优券
    boolean payNow, String requestNo                  // payNow 默认意图 + 下单幂等键
)
```

### 4.2 前端卡片 `AgentActionView`

`type=PLACE_ORDER` 时携带 `checkout` 对象（商品行、地址、原价、优惠、应付、支付说明）。加购卡片保持原字段，前端按 `type` 分支渲染，旧逻辑不受影响。

### 4.3 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/ai/chat` | 对话入口；响应 `pendingAction.type=PLACE_ORDER` 时渲染订单卡 |
| POST | `/api/ai/orders/{token}/confirm?payNow=true|false` | 确认下单；`payNow` 只对本次请求生效，对应"下单并支付"按钮 |
| DELETE | `/api/ai/orders/{token}` | 取消草稿 |
| POST | `/api/ai/actions/{token}/confirm` | 原加购确认，保持不变 |

`confirm` 响应 `AgentOrderView(orderNo, orderId, status, paymentStatus, totalAmount, paid, message)`。

## 5. 校验清单

**生成草稿（prepare）**

1. 登录态；商品 `status=1` 且有足够库存；单行数量 1~50，一次最多 10 种商品。
2. 同一商家（沿用订单服务"不支持跨商家合并结算"的约束，提前失败给可读提示）。
3. 地址：未指定 `addressId` 时取默认地址（`is_default` 优先，其次最新）；指定时必须属于当前用户，否则 403。
4. 优惠券：调用 `CouponService.preview` 自动选折扣最大的可用券；未达门槛则不带券。
5. 应付金额下限 0.01 元；生成 `requestNo`，写入 Redis。

**确认下单（confirm）**

1. 抢占删除 token，失败即 409。
2. 地址仍归属当前用户。
3. 逐行复核商品状态与库存，重新计算商品合计；与草稿原价不一致 → 409。
4. 券仍归属、可用、折扣一致；否则 → 409。
5. 调用 `OrderService.createFromItems`：复用现有事务（库存条件扣减、券锁定、明细写入、购物车项清理）与 `(user_id, request_no)` 幂等键。
6. 是否支付只由本次确认请求的 `payNow` 决定；草稿里的 `payNow` 只代表模型识别到的默认意图，用于前端把主按钮换成"下单并支付"，点"仅下单"不会扣款。调用演示支付失败 → 订单保留，返回失败原因。

## 6. 降级策略

| 场景 | 行为 |
| --- | --- |
| 未配置模型 / 模型异常 / 回答未通过事实校验 | `AiShoppingService#fallback`：CHECKOUT 意图走 `localCheckout` 规则兜底；其他意图继续只读事实渲染 |
| 规则兜底的识别范围 | 仅"购物车结算"（含"都买/全买"）与能唯一命中的商品（商品全名或品类词），数量取"2 件"这类显式表达，默认 1 件 |
| 多个候选商品 / 无地址 / 库存不足 | 不下单，返回具体原因与下一步，让用户补充信息 |
| Redis 不可用 | prepare 返回 503，提示稍后重试；不影响只读导购 |

## 7. 安全与隐私

- 草稿键按 `userId` 拼接，他人拿到 token 也读不到（404）；确认接口从 `UserContext` 取用户，不接受前端传 userId。
- 模型上下文中手机号脱敏为 `138****1234`；完整地址仅在服务端草稿与前端卡片中展示。
- 提示词明确：未明确说"一起付款"时 `payNow=false`；不得声称"已下单/已支付"；报错不得换工具绕过限制。
- MCP 外部进程仍只暴露读工具，理由不变：外部客户端没有前端确认卡片的闸门。

## 8. 验收

| 用例 | 覆盖 |
| --- | --- |
| `prepareSnapshotsAmountWithBestCouponWithoutCreatingOrder` | 金额/券/地址快照，草稿阶段零订单写入 |
| `prepareRejectsWhenStockIsNotEnough` | 库存不足提前失败 |
| `prepareFromCartRejectsCrossSellerOrder` | 跨商家合并被拒 |
| `prepareRejectsAddressOfAnotherUser` | 地址越权 403 |
| `prepareFailsWhenUserHasNoAddress` | 无地址给可读提示 |
| `confirmCreatesOrderOnceAndConsumesDraft` | 一次性 token + 重放 404 |
| `confirmRejectsWhenPriceChangedAfterPrepare` | 价格变动 409 且不落库 |
| `confirmPaysWhenUserAsksForIt` | payNow 触达支付 |
| `paymentFailureKeepsCreatedOrder` | 支付失败订单保留 |
| `draftIsNotVisibleToAnotherUser` | 草稿按用户隔离 |
| `prepareRejectsQuantityOutOfRange` | 数量边界 |
| `confirmSendsCartItemIdForCleanup` | 购物车结算后清理已下单项 |

## 9. 已知限制与后续

- 支付仍是演示支付（`/payments/{orderNo}/mock`）；接入真实渠道时只需替换 `confirm` 中的支付调用，草稿与确认闸门不变。
- 地址只支持"默认地址"或指定 `addressId`，对话内新增/切换地址需要额外工具（写操作同样要两段式）。
- 购物车结算依赖用户已勾选（`selected=1`），Agent 不会替用户修改勾选状态。
- 跨商家仍需拆单；若要做"一键多商家结算"，需在草稿层扩展为多订单并逐单确认。
- 未做 Agent 下单的转换率/放弃率埋点，目前只记录 `user_behavior` 的 `AI_ORDER` 行为。
