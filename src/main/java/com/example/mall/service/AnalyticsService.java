package com.example.mall.service;

import com.example.mall.mapper.RefundRecordMapper;
import com.example.mall.mapper.StatsMapper;
import com.example.mall.vo.ReportViews.Analytics;
import com.example.mall.vo.ReportViews.DailyStat;
import com.example.mall.vo.ReportViews.ProductSales;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * 经营分析：实收、退款、净收入与最近 7 天走势。
 *
 * <p>口径统一为"实收 − 实退"：实收取已支付订单金额，实退取退款流水，
 * 不再从售后状态反推。趋势按天补齐空洞，前端不需要自己做日期对齐。</p>
 */
@Service
public class AnalyticsService {
    private static final int TREND_DAYS = 7;
    private static final int TOP_PRODUCTS = 5;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final StatsMapper statsMapper;
    private final RefundRecordMapper refundMapper;

    public AnalyticsService(StatsMapper statsMapper, RefundRecordMapper refundMapper) {
        this.statsMapper = statsMapper;
        this.refundMapper = refundMapper;
    }

    public Analytics ofSeller(Long sellerId) {
        LocalDateTime since = trendStart();
        BigDecimal paid = amount(statsMapper.paidAmountOfSeller(sellerId));
        BigDecimal refund = amount(refundMapper.sumBySeller(sellerId));
        return new Analytics(paid, refund, net(paid, refund),
                statsMapper.paidOrdersOfSeller(sellerId),
                refundMapper.countBySeller(sellerId),
                fill(statsMapper.salesTrendOfSeller(sellerId, since)),
                fill(statsMapper.refundTrendOfSeller(sellerId, since)),
                statsMapper.topProductsOfSeller(sellerId, TOP_PRODUCTS).stream()
                        .map(row -> new ProductSales(row.getProductId(), row.getProductName(),
                                row.getQuantity() == null ? 0 : row.getQuantity(), amount(row.getAmount())))
                        .toList());
    }

    /** 平台口径：实收来自既有的订单汇总查询，退款与趋势沿用同一套统计。 */
    public Analytics ofPlatform(BigDecimal paidAmount, long paidOrders) {
        LocalDateTime since = trendStart();
        BigDecimal paid = amount(paidAmount);
        BigDecimal refund = amount(refundMapper.sumAll());
        return new Analytics(paid, refund, net(paid, refund), paidOrders, refundMapper.countAll(),
                fill(statsMapper.salesTrend(since)), fill(statsMapper.refundTrend(since)), List.of());
    }

    /** 净收入：负数按 0 处理，并统一成两位小数（max 会带回 scale=0 的零）。 */
    public static BigDecimal net(BigDecimal paid, BigDecimal refund) {
        return amount(amount(paid).subtract(amount(refund)).max(BigDecimal.ZERO));
    }

    static BigDecimal amount(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDateTime trendStart() {
        return LocalDate.now().minusDays(TREND_DAYS - 1L).atStartOfDay();
    }

    /** 按天补齐最近 7 天，缺失日期补 0，前端可以直接按顺序画。 */
    private List<DailyStat> fill(List<StatsMapper.DailyRow> rows) {
        Map<String, StatsMapper.DailyRow> indexed = new LinkedHashMap<>();
        for (StatsMapper.DailyRow row : rows) indexed.put(row.getDay(), row);
        LocalDate today = LocalDate.now();
        return IntStream.iterate(TREND_DAYS - 1, offset -> offset - 1).limit(TREND_DAYS)
                .mapToObj(offset -> today.minusDays(offset).format(DAY))
                .map(day -> {
                    StatsMapper.DailyRow row = indexed.get(day);
                    return new DailyStat(day,
                            row == null ? BigDecimal.ZERO : amount(row.getAmount()),
                            row == null || row.getOrders() == null ? 0 : row.getOrders());
                })
                .toList();
    }
}
