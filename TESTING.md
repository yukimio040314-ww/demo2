# 测试与验收

## 自动化验证

- 后端：`mvn test`（138 个用例：支付金额校验、签名、时间戳窗口、nonce 重放、重复流水、模拟支付开关、幂等与生产配置校验、券限领与状态机、发票状态机、NL 解析、审计哈希链、AI 会话原子追加与限流、收藏幂等与足迹投影、评价待回复计数条件、知识库关键词抽取与三级降级）
- 后端编译：`mvn -DskipTests compile`
- 前端：进入 `frontend` 执行 `npm run build`

## 功能测试清单

1. 使用 `buyer / 123456` 登录，浏览商品、搜索、查看详情、加购、结算、模拟支付、取消订单和确认收货。
2. 在 AI 面板验证预算筛选、商品对比、个性化推荐、订单状态和售后查询；确认返回 `intent` 与推荐商品 ID，刷新会话后仍可继续多轮对话。
3. 在已支付订单中申请售后；使用 `seller / 123456` 验证只能审核自己商品订单，使用 `admin / 123456` 验证可审核全部售后。
4. 伪造支付回调、修改金额、重复回调，均应被拒绝或幂等成功，不能重复记销量。
5. 支付回调防重放（T1.4）：
   - 同一 `nonce` 连发两次，第二次返回 409，订单与销量只变一次。
   - `timestamp` 取 10 分钟前，签名正确也应返回 401。
   - 金额签名为 `9.00` 但实际扣款 `10.00`，应返回金额不匹配，并留下 `status=FAILED` 的支付流水与 `fail_reason`。
   - 签名原文顺序调整（如把 timestamp 放到最前）后签名，应返回 401。
6. 停用账号后立即使用旧 Token 请求受保护接口，应返回 401；未知异常只返回 trace ID，不泄露堆栈。
6.1 鉴权集成测试（T1.5）：`mvn test -Dtest=AuthInterceptorIntegrationTest` 应 8 例全通过，覆盖无令牌、签名篡改、令牌过期、令牌吊销、账号停用、角色不符、令牌自称 ADMIN 但库为 BUYER、合法卖家；其中"角色以数据库为准"是关键断言——即使令牌声明 ADMIN，也按库里的 BUYER 拒绝。
7. 创建超过配置时长未支付的订单，定时任务应关闭订单并恢复库存；重复扫描不得重复回库存。

## 配置与安全验证

1. 以默认 profile 启动，确认后端监听 `8084` 且前端 `npm run dev` 的 `/api` 代理可直接访问（不再出现 502）。
2. 以 `SPRING_PROFILES_ACTIVE=prod` 且不注入密钥启动，应直接失败并提示 `JWT_SECRET`、`PAYMENT_CALLBACK_SECRET`、`MYSQL_PASSWORD` 缺失；补齐三项后应正常启动。
3. 登录后调用 `GET /api/users/me`，响应 JSON 中不得出现 `password` 字段；登录与资料接口同样不含口令哈希。
4. `mvn test` 应包含 `ProductionConfigGuardTest`（6 个用例，含生产环境禁止模拟支付）、`PaymentServiceTest`（10 个用例，含重复流水与已支付换流水号场景）、`ProductSpecServiceTest`（10 个用例，覆盖参数对齐、缺失、判优方向、并列最优与非法入参）、`AnswerFactGuardTest`（9 个用例，覆盖事实校验与白名单算术）、`AgentActionServiceTest`（9 个用例，覆盖草稿生成、库存复查、一次性确认与并发抢占）、`AuthInterceptorIntegrationTest`（8 个用例，覆盖鉴权拦截链路）、`ReviewServiceTest`（12 个用例，覆盖评价资格、重复提交、匿名脱敏、回复归属、隐藏原因与口碑聚合）、`AiConversationServiceTest`（6 个用例，覆盖属主校验、单命令原子追加、窗口截断与旧格式迁移）与 `AiRateLimiterTest`（4 个用例，覆盖超限 429、按用户隔离与 Redis 故障放行）、`FavoriteServiceTest`（5 个用例，覆盖重复收藏幂等、幂等取消、归属隔离与下架标记）与 `FootprintServiceTest`（8 个用例，覆盖足迹裁剪、偏好来源、个性化开关、清空同步删行为）。

## 配置

生产环境必须设置 `JWT_SECRET`、`MYSQL_PASSWORD`、`DEEPSEEK_API_KEY`（如启用 AI）、`PAYMENT_CALLBACK_SECRET`，不要在配置文件写入密钥。

## 收藏与浏览足迹（B03）

1. 商品详情页底部出现「收藏商品」，点击后变为「已收藏」并提示；再点一次取消，按钮回到「收藏商品」。
2. 重复收藏、重复取消都不报错，收藏列表始终只有一条（`user_id + product_id` 唯一键兜底）。
3. 个人中心「我的收藏」显示商品图、名称、价格与总数；商品下架或售罄时仍保留条目并标注「已下架或售罄」。
4. 收藏与足迹只对本人可见：用另一个账号查 `GET /api/favorites`、`GET /api/footprints` 的 `total` 为 0。
5. 连续两次打开同一商品详情页，足迹里只有一条且「浏览 2 次」，排序按最近浏览时间倒序；展示窗口为最近 90 天，存储上限 100 条。
6. 「浏览足迹」区块的个性化推荐开关：关闭后 `GET /api/footprints/personalization` 返回 false，AI「根据我的偏好推荐」退回销量热门榜；重新开启后恢复按足迹偏好排序。
7. 删除单条足迹、清空足迹后，`product_footprint` 与对应的 `user_behavior`（`VIEW`）同时删除，推荐不再引用已清除的数据；清空后总量为 0。

## 交易评价与商家回复（B05）

1. 买家确认收货后，订单页顶部出现「N 件商品待评价」提示；点「去评价」可选择星级、填写正文、勾选匿名并提交。
2. 未完成订单、他人订单、已全额退款订单均不能评价；同一订单明细重复提交返回「该商品已评价过」（`order_item_id` 唯一键兜底）。
3. 勾选匿名后，商品页显示"匿名用户"，接口响应中不出现用户名；未勾选时昵称按"首字符***末字符"脱敏。
4. 商品详情页评价区展示平均分、5→1 星分布与分页列表；追评与商家回复分行显示。
5. 商家在工作台「商品评价」页签只能回复本店商品的评价，每条仅一次；买家调用回复接口返回 403。
6. 管理员隐藏评价必须填写原因，操作写入 `audit_log`（`REVIEW_HIDE` / `REVIEW_RESTORE`）；隐藏后该条不再出现在商品页，口碑总数同步减少；恢复后回到统计中。
7. 评价资格边界：完成超过 30 天的新评价会被拒绝，提示"评价期限已过"。
8. 订单卡片入口：已完成的订单在操作区直接显示「去评价」（多条明细显示数量），全部评完后变为「已评价」标签，不需要回顶部横幅找入口。
9. 确认收货后页面自动切到「已完成」标签并刷新待评价，提示文案为"已确认收货，可在「已完成」中评价"。
10. 卖家工作台「商品评价」页签显示「N 待回复」角标，只统计可见且未回复的评价；回复后角标归零。买家调用 `/api/seller/reviews/pending-reply` 返回 403。

## 平台规则知识库（A02）

1. 问「退货退款需要什么条件」，回答只引用知识库原文，下方出现「依据 N 条平台规则」，展开可见标题、更新日期与摘要。
2. 问「优惠券能叠加吗」得到「一笔订单只能使用一张」，不会再被商品推荐淹没——该问题会被识别成导购意图，靠「规则优先于导购」兜住。
3. 问「你们支持货到付款吗」（资料未覆盖）明确回答「平台暂未公布该规则」，不编造。
4. 问「帮我推荐 500 以内的耳机」返回商品推荐且 `citations` 为空，导购链路不受知识库影响。
5. 设 `AI_ENABLED=false` 后重跑第 1 条，仍返回资料原文片段，而不是「暂时没有找到符合条件的商品」。
6. 管理员在工作台「知识库」页签新增条目后立即可被检索；下线某条后再问相关问题不再引用它，历史回答里的旧引用不受影响。
7. 同名词条重复提交被拒绝（标题唯一键）；买家调用管理端接口返回 403。
8. 检索三层降级：关键词全部命中 → OR 语义 → LIKE，全空时按「未查到」处理；单字关键词（如「券」）走 LIKE 兜底。

## MCP 服务端（能力出口）

1. `cd mcp-server && mvn package` 成功，产出 `target/mall-mcp-server.jar`（约 6 MB）。
2. 客户端配置后启动，`tools/list` 返回 4 个工具，且每个工具的 `inputSchema.type` 都是 `object`。
3. `search_products(keyword=降噪, maxPrice=500)` 返回商品，价格不超过上限。
4. `compare_products(productIds=[1,2,3])` 返回 `{products, specs}` 的参数对齐结果。
5. `compare_products` 只传 1 个 ID 时返回「需要 2 到 4 个商品 ID」，`isError=true`。
6. `get_product_detail(999999)` 返回「商品不存在或已下架」，`isError=true`，不抛协议异常。
7. 未配置 `MALL_TOKEN` 时 `list_my_orders` 返回明确提示，而不是空数组（否则会被误判为「没有订单」）。
8. 令牌过期时返回「登录已过期，请更新 MALL_TOKEN 后重启 MCP 客户端」。
9. 关闭客户端（stdin EOF）后 java 进程退出，无残留进程。
10. 主项目零改动：MCP 只调用现有 REST 接口，`e2e_check.py` 与 `mvn test` 不受影响。

## 操作审计与电子发票（R01 / C01）

1. 管理员审核任一商品后，`GET /api/admin/audit-logs` 应出现一条 `PRODUCT_AUDIT` 记录，包含操作人、角色、IP 与哈希；`GET /api/admin/audit-logs/verify` 返回 `valid=true`。
2. 连续执行 3 种以上管理/商家操作后再校验，链仍应通过（说明 prevHash 串联正确）。
3. 直接修改 `audit_log` 任一行的 `detail`（或删除中间一行），校验接口应返回 `valid=false` 并给出 `brokenId`；该演练需在独立测试库执行，生产库禁止改写审计表。
4. 买家对已完成订单申请开票：成功返回 `APPLIED`；同一订单再次申请返回"该订单已申请过发票"；未完成订单申请被拒。
5. 企业发票不填税号、或税号不足 15 位时被拒（400）。
6. 管理员开具后状态为 `ISSUED` 且生成 `INV` 前缀发票号；重复开具被拒。
7. 订单无「已通过」退款时红冲被拒；存在已通过退款后可红冲为 `VOIDED`。
8. 买家 `GET /api/invoices/mine` 只能看到自己的发票；非管理员访问 `GET /api/invoices` 返回 403。

## 自然语言搜索（S02）

1. `POST /api/products/nl-search` 传 `{"query":"500以内的降噪耳机，销量高的"}`：`resolved` 应为 `keyword=降噪, categoryId=数码类目, maxPrice=500, sort=sales`，`source=RULE`，`chips` 含四枚标签。
2. 未配置 `DEEPSEEK_API_KEY` 时功能仍可用（`source=RULE` 或 `FALLBACK`），不得报错；配置 Key 后模型可补全规则未识别的字段，`source=LLM`。
3. 恶意输入 `1=1; drop table product--`：返回 200，`source=FALLBACK`，只带一个关键词条件，不产生价格/类目/排序条件，查询结果与普通关键词搜索一致。
4. 超长（>200 字）请求体应返回 400；emoji 混排应正常解析且关键词中不含表情符号。
5. 前端搜索框输入"千元以内的咖啡机"：进入 `/?q=...&nl=1`，商品区顶部显示条件标签；点击"分类"标签后，网络面板应出现 `GET /api/products?...keyword=...&maxPrice=...`（普通分页接口），结果立即刷新，不再请求 `/nl-search`。
6. 删除全部标签后回到普通商品列表；直接在搜索框输入短词（如"耳机"）不走解析，URL 中无 `nl=1`。
7. 同一句连续请求两次，第二次命中 Redis 解析缓存（`mall:nl:parse:v1:*` 键存在，日志无模型调用）。
8. 在售约束不可被绕过：解析出的类目/价格不改变 `status=1` 过滤，下架商品不出现在结果中。

## 优惠券（店铺满减券）

1. 商家在「优惠券」页签新建券：优惠额大于门槛时应被拒（400）；结束时间早于开始时间或早于当前时间应被拒。
2. 买家在领券中心领取「满 300 减 50」，重复领取应提示"每人限领 1 张，你已达到上限"；把 `coupon.total_quantity` 改小到已领数量后再领，应提示"优惠券已领完"。
3. 领取未开始的券应提示"活动尚未开始"，领取已停用的券应提示"优惠券已停用"。
4. 购物车金额 899 元时试算：`GET /api/orders/preview/from-cart` 返回原价 899、优惠 0、应付 899；带 `userCouponId` 后返回优惠 50、应付 849，且 `bestUserCouponId` 为该券。
5. 金额未达门槛时试算的券应标记 `usable=false`，`reason` 形如"还差 ¥X 可用"。
6. 带券下单后订单 `original_amount=899`、`discount_amount=50`、`total_amount=849`，`user_coupon.status=LOCKED` 且 `order_id` 指向该订单。
7. 取消该订单：券回到 `AVAILABLE` 且 `order_id` 清空、库存恢复；重复取消返回"当前订单不可取消"，不会重复释放。
8. 再次下单并支付：券变为 `USED`，支付金额按 849 校验通过；再用同一张券下单应返回"优惠券已被使用或已锁定"。
9. 用 A 用户的 `userCouponId` 下 B 用户的订单，应返回 403"不能使用他人的优惠券"。
10. 并发验证：两个线程用不同商品、同一张券同时下单，应恰好 1 笔成功，另一笔返回"优惠券已被使用或已过期，请重新选择"。
11. 回归脚本：`python scripts/e2e_check.py`（241 项接口巡检，含并发同会话提问、越权会话号、收藏幂等与足迹清空、评价待回复角标、知识库引用与下线，结束后自动清理测试数据并还原库存/券量）；
    `python scripts/concurrency_check.py`（8 项并发断言：库存不超卖、券不超发、同用户限领不误杀）；
    `python scripts/mcp_check.py`（12 项 MCP 断言，走 stdio 与 `mcp-server/target/mall-mcp-server.jar` 做 JSON-RPC 握手，需先 `cd mcp-server && mvn package`）。
    三套脚本需要后端与本地 MySQL 可用，回调用例要求 `PAYMENT_CALLBACK_SECRET` 与启动参数一致（默认 `e2e-callback-secret`）。
11. 超时关单（`mall.order.unpaid-timeout-minutes`）执行后，未支付订单的券应回到 `AVAILABLE`；若券已过有效期则转 `EXPIRED`。
12. 前端：结算弹窗自动选中优惠最大的券并显示"商品金额 / 券优惠 / 应付"三行；删除或切换券后金额即时刷新；`/coupons` 的领取按钮点击后变为"每人限领 N 张"。
