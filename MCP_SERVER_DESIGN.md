# MCP Server 接入设计方案

> 定位：**能力出口**，不是新功能。把站内 Agent 已经用熟的受控工具，以 MCP 协议开放给外部客户端（Claude Desktop / Cursor / 其它 Agent）。
> 编写日期：2026-11-10｜实施位置：`F:/1.codex test/ai mall-pro`

---

## 0. 实施状态（2026-11-11）

已落地：`mcp-server/`（独立 module，产物 `target/mall-mcp-server.jar` 约 6 MB）、`MallMcpServer`、`MallApiClient`、`scripts/mcp_check.py`、`mcp-server/README.md`、客户端配置示例。

### 版本实测结果（推翻了方案里的两处假设）

用 `mvn dependency:get` 实测 `io.modelcontextprotocol.sdk:mcp:1.1.5`：

1. **`mcp-1.1.5.jar` 是空壳**，只有 `META-INF`，实际代码在 `mcp-core` + `mcp-json-jackson3`（依赖传递引入）。
2. **1.1.5 用的是 Jackson 3，不是 Jackson 2**。方案 2.2 节「锁 1.1.x 因为与 Boot 3.3 同为 Jackson 2」的理由不成立。

第 2 点不影响结论：独立进程不共享 Spring 的 Jackson，不存在冲突；代码里也没有直接依赖 Jackson 的版本——JSON 统一走 SDK 的 `McpJsonMapper` 抽象，底层是 Jackson 2 还是 3 都波及不到 `MallApiClient`。

### API 与方案示例的差异

| 方案里写的 | 1.1.5 实际 |
| --- | --- |
| `new StdioServerTransportProvider(ObjectMapper)` | 需要 `McpJsonMapper`，实现类是 `JacksonMcpJsonMapper(JsonMapper)` |
| `new Tool(name, desc, schemaString)` | 只有 7 参构造；用 `Tool.builder().inputSchema(mapper, jsonString)` |
| `GET /api/orders` 支持 `status` 参数 | `list()` 无参，改为取全量后本地过滤，保持零业务改动 |

### 一处方案外的新增

方案验收第 8 条要求「断开客户端后进程退出」，但 SDK 不提供关闭回调，`build()` 后主线程若直接结束，进程会被回收；若 `join()` 又永远等不到退出。做法是**用 `FilterInputStream` 包一层 `System.in`，读到 EOF 时 release 一个 `CountDownLatch`**，主线程据此返回，shutdown hook 再 `closeGracefully()`。

### 验证

| 项目 | 结果 |
| --- | --- |
| `build` | 独立 module 构建成功，fat jar 6 MB |
| `scripts/mcp_check.py` | **12/12 通过**（握手、4 工具清单、参数 schema、搜索/对比/详情、数量校验、不存在商品、无令牌/有令牌/过期令牌、断连退出） |
| 主项目回归 | `mvn test` 138 例、`e2e_check.py` 241/241、并发 8/8，均未受影响 |
| 零业务改动 | 未修改 `src/main/java` 任何文件 |

### 一处未覆盖的验收

第 6 条「只返回该买家自己的订单」在脚本里只验证到「配置令牌后接口可用（空数组）」。订单归属由后端 `orderService.list(userId)` 保证，MCP 只是原样转发 `Authorization`，无法绕过；若要脚本级证明，需要给测试账号真实下单，成本高于收益。

---

## 1. 结论先说

**做，但只做只读工具，且做成独立进程。**

一句话价值：同一套业务能力，站内 Agent 通过工具调用使用它，外部 AI 客户端通过 MCP 使用它——能力只有一份，出口有两个。

三条不做：

- **不暴露写操作**（加购、下单、退款、取消）。MCP 客户端是第三方界面，无法承载"草稿 + 用户确认"的两段式闸门；资金与交易类操作必须回站内页面完成。这条与现有 S04 纪律一致。
- **不引入 Spring AI**。项目已经用 LangChain4j，再引入 Spring AI 1.0 会出现两套 AI 抽象并存，且 Spring AI 1.0 对 Boot 版本有更高要求，为一个出口功能去升 Boot 不划算。
- **不做 SSE / Streamable HTTP 的服务端**。首期只做 stdio，客户端本地拉起进程即可，不占端口、不加鉴权面。

---

## 2. 选型：为什么是官方 SDK + 独立 stdio 进程

### 2.1 三个候选

| 方案 | 依赖 | 优点 | 致命问题 |
| --- | --- | --- | --- |
| A. Spring AI `spring-ai-starter-mcp-server` | `org.springframework.ai` | 注解式，代码最少 | 引入 Spring AI 1.0（Boot 版本要求更高）；与 LangChain4j 并存；为一个出口功能升级整个运行时，风险不对等 |
| B. 官方 Java SDK 嵌入主应用（HTTP/SSE） | `io.modelcontextprotocol.sdk:mcp` | 复用 Service，无网络跳转 | 2.x 默认 Jackson 3、SSE 已弃用；1.1.x 的 SSE 接 Spring MVC 需要 servlet 适配，踩坑成本高于收益 |
| **C. 官方 Java SDK，独立 stdio 进程，内部调 REST** | 同上，独立 module | 与主应用零耦合；日志不污染协议流；依赖冲突风险为零 | 多一次 HTTP 跳转（本地，可忽略） |

**选 C。** 关键理由是 stdio 模式的隐形陷阱：**协议走 stdout，而 Spring Boot 默认把日志打到 stdout**。同进程做 stdio，日志会把 JSON-RPC 流冲成乱码，客户端表现为"连上了但没有工具"。独立进程里不开 Spring Boot 日志，这个坑直接消失。

### 2.2 版本选择

官方 SDK 当前 2.x（2.0.0 于 2026-06 GA，2.1.0 于 2026-10），1.1.x 只收安全补丁。但 2.x 默认 Jackson 3，且 SSE 传输被标记弃用。

**建议锁 1.1.x**：Jackson 2 与 Spring Boot 3.3 一致，stdio 示例成熟，API 与本方案代码一致。理由是"出口功能不值得为协议新特性承担升级风险"，不是因为 2.x 不好。实施时若发现 1.1.x 已不可获取，再评估 2.0 的 Jackson 2 模块。

---

## 3. 工具清单（首期 4 个）

| 工具名 | 入参 | 转发到 | 是否需要身份 | 说明 |
| --- | --- | --- | --- | --- |
| `search_products` | `keyword?`, `maxPrice?`, `limit?` | `GET /api/products` | 否 | 只在售、有库存；默认 10 条 |
| `compare_products` | `productIds[]`（2–4 个） | `GET /api/products/compare` | 否 | 返回结构化参数对齐结果，含最优标记 |
| `get_product_detail` | `productId` | `GET /api/products/{id}` | 否 | 含库存、销量、口碑 |
| `list_my_orders` | `status?`, `limit?` | `GET /api/orders` | **是** | 只返回令牌所属用户自己的订单 |

**刻意不做的**：`add_to_cart`、`create_order`、`apply_refund`。原因见第 6 节。

> 如果 A02 知识库先落地，这里可以再加第 5 个只读工具 `ask_store_policy`，MCP 侧就具备了"查商品 + 查规则"的完整问答能力。这是 RAG 与 MCP 的组合点。

---

## 4. 身份与授权

stdio 进程没有登录态，用环境变量注入：

```json
{
  "mcpServers": {
    "ai-mall": {
      "command": "java",
      "args": ["-jar", "F:/1.codex test/ai mall-pro/mcp-server/target/mall-mcp-server.jar"],
      "env": { "MALL_BASE_URL": "http://127.0.0.1:8084", "MALL_TOKEN": "<用户登录后的 JWT>" }
    }
  }
}
```

规则：

- `MALL_TOKEN` 缺失时，工具列表**仍然完整暴露**，但调用订单类工具返回明确错误："未配置访问令牌，请在 MCP 配置中设置 MALL_TOKEN"。不静默返回空列表——否则调用方会误判为"没有订单"。
- 令牌过期返回 401，工具层翻译成"登录已过期，请更新 MALL_TOKEN 后重启客户端"，而不是抛堆栈。
- 服务端不需要新增鉴权机制：现有 `AuthInterceptor` 已经校验 JWT，MCP 只是把 header 原样转发。

安全边界要写清楚：**MCP 令牌能看到的，与商城登录用户能看到的完全一致**，没有额外权限提升。这是能说出口的承诺。

---

## 5. 核心骨架

独立 module（`mcp-server/`），不依赖 Spring 上下文：

```java
public final class MallMcpServer {
    public static void main(String[] args) {
        var client = new MallApiClient(
                System.getenv().getOrDefault("MALL_BASE_URL", "http://127.0.0.1:8084"),
                System.getenv("MALL_TOKEN"));

        var server = McpServer.sync(new StdioServerTransportProvider(new ObjectMapper()))
                .serverInfo("ai-mall", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(
                        searchProducts(client),
                        compareProducts(client),
                        getProductDetail(client),
                        listMyOrders(client))
                .build();

        Runtime.getRuntime().addShutdownHook(new Thread(server::closeGracefully));
    }

    private static McpServerFeatures.SyncToolSpecification searchProducts(MallApiClient client) {
        var schema = """
            {"type":"object","properties":{
              "keyword":{"type":"string","description":"商品关键词，如 降噪耳机"},
              "maxPrice":{"type":"number","description":"价格上限（元）"},
              "limit":{"type":"integer","description":"返回条数，默认 10，最大 20"}
            }}
            """;
        return new McpServerFeatures.SyncToolSpecification(
                new McpSchema.Tool("search_products", "按关键词与预算搜索在售商品", schema),
                (exchange, request) -> {
                    try {
                        var result = client.searchProducts(
                                (String) request.arguments().get("keyword"),
                                toBigDecimal(request.arguments().get("maxPrice")),
                                toInt(request.arguments().get("limit"), 10));
                        return new McpSchema.CallToolResult(result, false);
                    } catch (MallApiException exception) {
                        // 业务失败也要以 tool result 返回，让模型看到原因，而不是抛协议错误
                        return new McpSchema.CallToolResult(exception.getMessage(), true);
                    }
                });
    }
}
```

三个实现细节值得注意：

1. **业务失败不抛异常**，用 `CallToolResult(isError=true)` 返回。否则客户端只看到"tool call failed"，模型拿不到"库存不足"这类可用信息。
2. **参数 schema 写成字符串常量**，避免依赖额外 JSON Schema 库；2–4 个工具不值得引依赖。
3. **`ShutdownHook` 优雅关闭**，否则客户端切会话时进程残留。

`MallApiClient` 就是一个薄封装：`HttpClient` + 统一超时（3 秒）+ 把 `{"code":401}` 翻译成可读错误。不引 Spring 的 `RestClient`，保持 module 零 Spring 依赖。

---

## 6. 为什么不暴露写操作

现有站内 Agent 的写操作是两段式：`prepareAddToCart` 生成草稿（Redis，10 分钟 TTL）→ 前端渲染确认卡片 → 用户点确认 → `POST /api/ai/actions/{token}/confirm` 才真正落库。

MCP 客户端（Claude Desktop、Cursor）没有这个界面。如果直接暴露 `add_to_cart`：

- 模型调用即落库，没有用户二次确认；
- 令牌对应的用户可能根本不在看那个客户端；
- 一旦扩展到下单，就是"AI 替用户花钱"。

所以首期只读。这个取舍写在文档里比藏起来好——答辩被问到"为什么不让 AI 直接下单"时，答案是现成的。

---

## 7. 与现有代码的关系

**零业务改动**。`mcp-server` 只调用已有的 REST 接口，不碰 `src/main/java` 任何文件。

唯一可能的主应用改动是可选的：如果希望订单工具支持按状态筛选，`GET /api/orders` 现在已经支持 `status` 参数，无需改。

这一点很重要：MCP 不引入新的业务分支，因此不增加回归面，`e2e_check.py` 不受影响。MCP 自己的验收靠一个独立的 `scripts/mcp_check.py`（用官方 SDK 的 client 连本地 server，跑 4 个工具各一次）。

---

## 8. 验收用例

| # | 场景 | 期望 |
| --- | --- | --- |
| 1 | 客户端启动，列出工具 | 4 个工具，描述与参数 schema 完整 |
| 2 | `search_products(keyword="降噪耳机", maxPrice=500)` | 返回 2–3 件在售商品，含价格与库存 |
| 3 | `compare_products([1,2,3])` | 返回参数对齐结果与最优标记 |
| 4 | `get_product_detail(999999)` | `isError=true`，信息为"商品不存在或已下架" |
| 5 | 未配置 `MALL_TOKEN` 时 `list_my_orders` | `isError=true`，提示配置令牌，不是"暂无订单" |
| 6 | 配置买家令牌后 `list_my_orders` | 只返回该买家自己的订单 |
| 7 | 配置过期令牌 | 返回"登录已过期"，不抛堆栈 |
| 8 | 断开客户端 | 进程退出，无残留 java 进程 |

---

## 9. 工作量与风险

| 步骤 | 内容 | 预估 |
| --- | --- | --- |
| 1 | 独立 module + SDK 依赖 + 日志静音 | 0.2 天 |
| 2 | `MallApiClient`（4 个方法 + 错误翻译） | 0.2 天 |
| 3 | 4 个工具的 schema 与 handler | 0.3 天 |
| 4 | `scripts/mcp_check.py` 自动化验证 | 0.2 天 |
| 5 | 客户端配置示例 + README 说明 | 0.1 天 |
| **合计** | | **约 1 天** |

风险：

| 风险 | 应对 |
| --- | --- |
| stdio 日志污染协议流 | 独立进程不做 Spring Boot 日志；只用 `System.err` 输出诊断 |
| SDK 版本 API 变动 | 锁 1.1.x；版本坐标在实施时用 `mvn dependency:get` 实测确认，不照抄博客 |
| 令牌长期有效带来的越权顾虑 | 演示用短期 JWT；文档写明"令牌权限 = 商城登录权限，无提升" |
| 客户端配置路径含空格（`F:/1.codex test/`） | 配置里用引号包裹；`scripts/mcp_check.py` 用绝对路径 |
| 演示现场客户端连不上 | 保留 `mcp_check.py` 作为断网/离线时的等价演示手段 |

---

## 10. 与 RAG 的关系，以及先后顺序

两者不是竞争关系，是互补：

- **RAG 让 Agent 更懂业务**（知道平台规则），价值体现在回答质量，工作量 2.5 天。
- **MCP 让能力被更多人用**（外部客户端可调用），价值体现在架构开放，工作量 1 天。

如果时间紧，**建议先做 MCP**：投入 1 天、不碰业务逻辑、回归面为零，演示时"在 Claude Desktop 里直接查这个商城的商品"这种画面感比"回答更准确"更容易被记住。

如果按论文完整性排，先做 RAG 更顺：MCP 的第 5 个工具（`ask_store_policy`）要等知识库落地才有内容可开放。

---

## 11. 与论文的对应点

- **架构层面**：同一 Service 层，两种消费方式（站内 Agent 工具调用 / 外部 MCP 协议），可作为"能力复用与出口解耦"的设计段落。
- **安全层面**：只读边界 + 令牌权限不提升 + 写操作必须回站内，三条约束构成"Agent 能力开放的安全底线"，与 S04 的两段式闸门前后呼应。
- **诚信层面**：明确写"未做写操作、未做 SSE/HTTP 传输、未宣称生产级多租户"，不把 demo 说成产品。
