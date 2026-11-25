package com.example.mall.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 商城 REST 接口的薄封装：只做转发、超时和错误翻译。
 *
 * <p>刻意不引 Spring 的 RestClient，也不直接用某个 Jackson 版本——JSON 交给 SDK 的
 * {@link McpJsonMapper}，这样 Jackson 2/3 的切换不会波及这里。</p>
 */
public final class MallApiClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final int MAX_LIMIT = 20;

    private final String baseUrl;
    private final String token;
    private final McpJsonMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public MallApiClient(String baseUrl, String token, McpJsonMapper mapper) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.mapper = mapper;
    }

    public String searchProducts(String keyword, Double maxPrice, Integer limit) {
        StringBuilder path = new StringBuilder("/api/products?page=1&size=").append(clamp(limit, 10));
        if (keyword != null && !keyword.isBlank()) path.append("&keyword=").append(encode(keyword));
        if (maxPrice != null && maxPrice > 0) path.append("&maxPrice=").append(maxPrice);
        return get(path.toString(), false);
    }

    public String compareProducts(List<Long> productIds) {
        String ids = productIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        return get("/api/products/compare?ids=" + ids, false);
    }

    public String productDetail(Long productId) {
        try {
            return get("/api/products/" + productId, false);
        } catch (MallApiException exception) {
            if (exception.getMessage() != null && exception.getMessage().contains("404")) {
                throw new MallApiException("商品不存在或已下架（id=" + productId + "）");
            }
            throw exception;
        }
    }

    /**
     * 订单接口已支持分页与状态筛选（返回 PageResult），条件直接传给服务端，
     * 不再取全量后本地过滤。
     */
    @SuppressWarnings("unchecked")
    public String myOrders(String status, Integer limit) {
        StringBuilder path = new StringBuilder("/api/orders?page=1&size=").append(clamp(limit, 5));
        if (status != null && !status.isBlank()) {
            path.append("&status=").append(status.trim().toUpperCase());
        }
        String body = get(path.toString(), true);
        Map<String, Object> page;
        try {
            page = mapper.readValue(body, Map.class);
        } catch (IOException exception) {
            throw new MallApiException("订单响应无法解析");
        }
        Object records = page.get("records");
        try {
            return mapper.writeValueAsString(records == null ? List.of() : records);
        } catch (IOException exception) {
            return body;
        }
    }

    private String get(String path, boolean auth) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(TIMEOUT).header("Accept", "application/json").GET();
        if (auth) {
            if (token == null || token.isBlank()) {
                throw new MallApiException("未配置访问令牌：请在 MCP 客户端配置的 env 里设置 MALL_TOKEN"
                        + "（商城登录后拿到的 JWT），否则只能使用商品类只读工具");
            }
            builder.header("Authorization", "Bearer " + token);
        }

        HttpResponse<String> response;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MallApiException("请求商城接口被中断");
        } catch (IOException exception) {
            throw new MallApiException("无法连接商城服务（" + baseUrl + "）：请先启动后端");
        }

        if (response.statusCode() == 401) {
            throw new MallApiException("登录已过期，请更新 MALL_TOKEN 后重启 MCP 客户端");
        }
        if (response.statusCode() >= 400) {
            throw new MallApiException("商城接口返回 " + response.statusCode() + "，请检查请求参数或服务状态");
        }
        return unwrap(response.body());
    }

    /** 主应用统一返回 {code,message,data}，工具只把 data 交给模型。 */
    @SuppressWarnings("unchecked")
    private String unwrap(String body) {
        Map<String, Object> root;
        try {
            root = mapper.readValue(body, Map.class);
        } catch (IOException exception) {
            throw new MallApiException("商城返回了无法解析的响应");
        }
        Object code = root.get("code");
        if (code instanceof Number number) {
            // 主应用把未登录打包成 200/4xx + code=401，所以这里也要翻译，不能只认 HTTP 状态码
            if (number.intValue() == 401) {
                throw new MallApiException("登录已过期，请更新 MALL_TOKEN 后重启 MCP 客户端");
            }
            if (number.intValue() != 0) {
                Object message = root.get("message");
                throw new MallApiException(message == null ? "商城接口返回失败" : String.valueOf(message));
            }
        } else {
            throw new MallApiException("商城接口返回失败");
        }
        Object data = root.get("data");
        if (data == null) return "{}";
        try {
            return mapper.writeValueAsString(data);
        } catch (IOException exception) {
            return String.valueOf(data);
        }
    }

    private int clamp(Integer limit, int fallback) {
        if (limit == null || limit <= 0) return fallback;
        return Math.min(limit, MAX_LIMIT);
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
