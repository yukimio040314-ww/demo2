package com.example.mall.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.databind.json.JsonMapper;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;

/**
 * 商城能力的 MCP 出口（stdio，只读）。
 *
 * <p>为什么是独立进程而不是嵌进主应用：MCP 的 stdio 传输走 stdout，而 Spring Boot 默认把日志也打到
 * stdout。同进程里两者会互相踩，客户端表现为"连上了但工具列表为空"，排查成本极高。独立进程不开
 * Spring Boot 日志，这个问题不存在。</p>
 *
 * <p>为什么只有只读工具：站内写操作依赖"草稿 → 前端确认卡片 → 用户点击"的两段式闸门，
 * MCP 客户端没有这个界面。放开写操作等于让模型替用户下单。</p>
 */
public final class MallMcpServer {
    private static final String SEARCH_SCHEMA = """
            {"type":"object","properties":{
              "keyword":{"type":"string","description":"商品关键词，例如 降噪耳机"},
              "maxPrice":{"type":"number","description":"价格上限，单位元"},
              "limit":{"type":"integer","minimum":1,"maximum":20,"description":"返回条数，默认 10"}
            }}""";

    private static final String COMPARE_SCHEMA = """
            {"type":"object","properties":{
              "productIds":{"type":"array","items":{"type":"integer"},"minItems":2,"maxItems":4,
                "description":"要对比的商品 ID，2 到 4 个"}
            },"required":["productIds"]}""";

    private static final String DETAIL_SCHEMA = """
            {"type":"object","properties":{
              "productId":{"type":"integer","description":"商品 ID"}
            },"required":["productId"]}""";

    private static final String ORDERS_SCHEMA = """
            {"type":"object","properties":{
              "status":{"type":"string","enum":["PENDING_PAYMENT","PAID","SHIPPED","COMPLETED","CANCELLED"],
                "description":"按订单状态筛选，不传则返回最近订单"},
              "limit":{"type":"integer","minimum":1,"maximum":20,"description":"返回条数，默认 5"}
            }}""";

    private MallMcpServer() {
    }

    public static void main(String[] args) throws InterruptedException {
        String baseUrl = env("MALL_BASE_URL", "http://127.0.0.1:8084");
        String token = System.getenv("MALL_TOKEN");

        McpJsonMapper mapper = new JacksonMcpJsonMapper(JsonMapper.builder().build());
        MallApiClient client = new MallApiClient(baseUrl, token, mapper);

        // 包一层 stdin：客户端关闭连接时 read 返回 -1，据此结束主线程让进程退出，
        // 否则客户端断开后 java 进程会一直滞留。
        CountDownLatch stdinClosed = new CountDownLatch(1);
        InputStream guardedStdin = new FilterInputStream(System.in) {
            @Override
            public int read() throws IOException {
                int value = super.read();
                if (value < 0) stdinClosed.countDown();
                return value;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int read = super.read(buffer, offset, length);
                if (read < 0) stdinClosed.countDown();
                return read;
            }
        };

        StdioServerTransportProvider transport = new StdioServerTransportProvider(mapper, guardedStdin, System.out);
        McpSyncServer server = McpServer.sync(transport)
                .serverInfo("ai-mall", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(
                        searchProducts(client, mapper),
                        compareProducts(client, mapper),
                        productDetail(client, mapper),
                        myOrders(client, mapper))
                .build();

        Runtime.getRuntime().addShutdownHook(new Thread(server::closeGracefully));
        // 诊断信息一律用英文并只走 stderr：stdout 是 JSON-RPC 通道，
        // 而 Windows 控制台默认 GBK 编码，中文 stderr 会让按 UTF-8 读的客户端解码失败。
        System.err.println("[ai-mall] MCP server ready, backend=" + baseUrl
                + ", token=" + (token == null || token.isBlank() ? "missing (order tools will explain)" : "configured"));

        stdinClosed.await();
    }

    private static McpServerFeatures.SyncToolSpecification searchProducts(MallApiClient client, McpJsonMapper mapper) {
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("search_products")
                .description("按关键词与预算搜索商城在售商品，返回价格、库存与简介")
                .inputSchema(mapper, SEARCH_SCHEMA)
                .build();
        return new McpServerFeatures.SyncToolSpecification(tool, (exchange, request) -> {
            Map<String, Object> args = arguments(request);
            try {
                return text(client.searchProducts(string(args, "keyword"), decimal(args, "maxPrice"), integer(args, "limit", 10)), false);
            } catch (RuntimeException exception) {
                return text(describe(exception), true);
            }
        });
    }

    private static McpServerFeatures.SyncToolSpecification compareProducts(MallApiClient client, McpJsonMapper mapper) {
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("compare_products")
                .description("按结构化参数逐项对比 2 到 4 个商品，返回对齐结果与最优标记")
                .inputSchema(mapper, COMPARE_SCHEMA)
                .build();
        return new McpServerFeatures.SyncToolSpecification(tool, (exchange, request) -> {
            List<Long> ids = ids(arguments(request));
            if (ids.size() < 2 || ids.size() > 4) {
                return text("需要 2 到 4 个商品 ID，当前收到 " + ids.size() + " 个", true);
            }
            try {
                return text(client.compareProducts(ids), false);
            } catch (RuntimeException exception) {
                return text(describe(exception), true);
            }
        });
    }

    private static McpServerFeatures.SyncToolSpecification productDetail(MallApiClient client, McpJsonMapper mapper) {
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("get_product_detail")
                .description("按 ID 获取商品详情，含价格、库存、销量与品牌")
                .inputSchema(mapper, DETAIL_SCHEMA)
                .build();
        return new McpServerFeatures.SyncToolSpecification(tool, (exchange, request) -> {
            Map<String, Object> args = arguments(request);
            Integer productId = integer(args, "productId", -1);
            if (productId == null || productId <= 0) {
                return text("请提供有效的商品 ID", true);
            }
            try {
                return text(client.productDetail(productId.longValue()), false);
            } catch (RuntimeException exception) {
                return text(describe(exception), true);
            }
        });
    }

    private static McpServerFeatures.SyncToolSpecification myOrders(MallApiClient client, McpJsonMapper mapper) {
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("list_my_orders")
                .description("查询当前令牌所属用户的订单，需要配置 MALL_TOKEN；只返回自己的订单")
                .inputSchema(mapper, ORDERS_SCHEMA)
                .build();
        return new McpServerFeatures.SyncToolSpecification(tool, (exchange, request) -> {
            Map<String, Object> args = arguments(request);
            try {
                return text(client.myOrders(string(args, "status"), integer(args, "limit", 5)), false);
            } catch (RuntimeException exception) {
                return text(describe(exception), true);
            }
        });
    }

    private static McpSchema.CallToolResult text(String body, boolean error) {
        return new McpSchema.CallToolResult(List.<McpSchema.Content>of(new McpSchema.TextContent(body)), error, null, null);
    }

    /** 业务失败也走 tool result：抛协议错误的话，模型只能看到 "tool call failed"，拿不到原因。 */
    private static String describe(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private static Map<String, Object> arguments(McpSchema.CallToolRequest request) {
        Map<String, Object> args = request.arguments();
        return args == null ? Map.of() : args;
    }

    private static String string(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Double decimal(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value instanceof Number number) return number.doubleValue();
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Integer integer(Map<String, Object> args, String key, int fallback) {
        Object value = args.get(key);
        if (value instanceof Number number) return number.intValue();
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    @SuppressWarnings("unchecked")
    private static List<Long> ids(Map<String, Object> args) {
        Object value = args.get("productIds");
        if (!(value instanceof List<?> raw)) return List.of();
        return raw.stream().filter(Objects::nonNull).map(item -> {
            if (item instanceof Number number) return number.longValue();
            try {
                return Long.parseLong(String.valueOf(item).trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }).filter(Objects::nonNull).toList();
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
