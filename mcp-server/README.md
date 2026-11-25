# mall-mcp-server

把智选商城的能力以 MCP 协议开放给外部 AI 客户端（Claude Desktop、Cursor 等）。
**只读、独立进程、不依赖 Spring**。

## 为什么是独立进程

MCP 的 stdio 传输走 **stdout**，而 Spring Boot 默认把日志也打到 stdout。同进程里两者会互相踩，
客户端表现成「连上了但工具列表为空」，排查成本极高。独立进程不开 Spring Boot 日志，这个问题不存在。

顺带的好处：与主应用零依赖耦合，不引第二套 AI 抽象，也不增加主应用的回归面。

## 构建

```bash
cd mcp-server
mvn package
# 产物：target/mall-mcp-server.jar（约 6 MB，含依赖）
```

需要 JDK 21。依赖走 `https://maven.aliyun.com/repository/public`（pom 里已声明，
因为部分机器的 `settings.xml` 配的是 http 镜像，Maven 3.8+ 会拦截）。

## 客户端配置

先启动主应用（默认 8084），再在客户端配置里加：

```json
{
  "mcpServers": {
    "ai-mall": {
      "command": "java",
      "args": ["-jar", "F:/1.codex test/ai mall-pro/mcp-server/target/mall-mcp-server.jar"],
      "env": {
        "MALL_BASE_URL": "http://127.0.0.1:8084",
        "MALL_TOKEN": "<商城登录后的 JWT，可选>"
      }
    }
  }
}
```

- 路径含空格时保持引号包裹；`F:/` 正斜杠在 Windows 上可用。
- 不填 `MALL_TOKEN` 也能用：3 个商品类工具正常，`list_my_orders` 会明确提示去配置令牌，
  **不会**静默返回空列表（否则调用方会误判成「这个人没有订单」）。
- 改完 `env` 需要重启客户端，进程不会热读环境变量。

## 工具清单（4 个，全部只读）

| 工具 | 入参 | 转发到 | 需要令牌 |
| --- | --- | --- | --- |
| `search_products` | `keyword?` `maxPrice?` `limit?` | `GET /api/products` | 否 |
| `compare_products` | `productIds[2-4]` | `GET /api/products/compare` | 否 |
| `get_product_detail` | `productId` | `GET /api/products/{id}` | 否 |
| `list_my_orders` | `status?` `limit?` | `GET /api/orders` | **是** |

## 刻意不做的：写操作

站内 Agent 的写操作是两段式的：`prepareAddToCart` 生成草稿（Redis，10 分钟 TTL）→ 前端渲染
确认卡片 → 用户点「确认」→ 才真正落库。

MCP 客户端没有这个界面。一旦暴露 `add_to_cart`，就是「模型调用即落库」，没有用户二次确认；
扩展到下单就是「AI 替用户花钱」。所以首期只读——这个边界是有意划的，不是没做完。

## 安全边界

**MCP 令牌能看到的，与商城登录用户能看到的完全一致，没有权限提升。**

- 令牌只是原样转发到 `Authorization: Bearer`，由主应用现有 `AuthInterceptor` 校验；
- `list_my_orders` 背后是 `orderService.list(userId)`，查不到别人的订单；
- 令牌过期返回「登录已过期，请更新 MALL_TOKEN 后重启客户端」，不抛堆栈。

## 验证

```bash
python scripts/mcp_check.py
```

脚本直接走 stdio 与 java 进程做 JSON-RPC 握手，不依赖任何 MCP 客户端，
覆盖 12 项：握手、工具清单、参数 schema、搜索/对比/详情、数量校验、不存在的商品、
无令牌/有令牌/过期令牌三种订单场景、断连后进程退出。

答辩现场装不上 Claude Desktop 时，这个脚本是等价演示手段。

## 诊断

启动信息只写 stderr 且用英文——Windows 控制台默认 GBK，中文 stderr 会让按 UTF-8 读的客户端解码失败。
如果客户端显示「已连接但无工具」，先看 stderr 有没有 `MCP server ready`，再看 jar 路径是否含空格未加引号。
