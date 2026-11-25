package com.example.mall.service;

import com.example.mall.mapper.RefundRecordMapper;
import com.example.mall.mapper.StatsMapper;
import com.example.mall.vo.ReportViews.Analytics;
import com.example.mall.vo.ReportViews.DailyStat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;

class AnalyticsServiceTest {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private StatsMapper statsMapper;
    private RefundRecordMapper refundMapper;
    private AnalyticsService service;

    @BeforeEach
    void setUp() {
        statsMapper = Mockito.mock(StatsMapper.class);
        refundMapper = Mockito.mock(RefundRecordMapper.class);
        service = new AnalyticsService(statsMapper, refundMapper);
        Mockito.when(statsMapper.salesTrendOfSeller(anyLong(), any())).thenReturn(List.of());
        Mockito.when(statsMapper.refundTrendOfSeller(anyLong(), any())).thenReturn(List.of());
        Mockito.when(statsMapper.topProductsOfSeller(anyLong(), anyInt())).thenReturn(List.of());
    }

    @Test
    void netIsPaidMinusRefundAndNeverNegative() {
        assertEquals(new BigDecimal("70.00"), AnalyticsService.net(new BigDecimal("100.00"), new BigDecimal("30.00")));
        assertEquals(new BigDecimal("0.00"), AnalyticsService.net(new BigDecimal("10.00"), new BigDecimal("30.00")));
        assertEquals(new BigDecimal("10.00"), AnalyticsService.net(new BigDecimal("10.00"), null));
    }

    @Test
    void sellerAnalyticsFillsSevenDaysAndKeepsNetConsistent() {
        String today = LocalDate.now().format(DAY);
        StatsMapper.DailyRow row = new StatsMapper.DailyRow();
        row.setDay(today);
        row.setAmount(new BigDecimal("300.00"));
        row.setOrders(2L);
        Mockito.when(statsMapper.paidAmountOfSeller(9L)).thenReturn(new BigDecimal("1000.00"));
        Mockito.when(refundMapper.sumBySeller(9L)).thenReturn(new BigDecimal("250.00"));
        Mockito.when(statsMapper.paidOrdersOfSeller(9L)).thenReturn(4L);
        Mockito.when(refundMapper.countBySeller(9L)).thenReturn(1L);
        Mockito.when(statsMapper.salesTrendOfSeller(anyLong(), any())).thenReturn(List.of(row));

        Analytics analytics = service.ofSeller(9L);

        assertEquals(new BigDecimal("1000.00"), analytics.paidAmount());
        assertEquals(new BigDecimal("250.00"), analytics.refundAmount());
        assertEquals(new BigDecimal("750.00"), analytics.netAmount());
        assertEquals(4L, analytics.paidOrders());
        assertEquals(1L, analytics.refundCount());
        // 趋势固定 7 天，缺的日子补 0，最后一天是今天
        assertEquals(7, analytics.salesTrend().size());
        assertEquals(today, analytics.salesTrend().get(6).day());
        assertEquals(new BigDecimal("300.00"), analytics.salesTrend().get(6).amount());
        assertEquals(0, analytics.salesTrend().get(0).amount().signum());
        assertEquals(7, analytics.refundTrend().size());
    }

    @Test
    void platformAnalyticsUsesRefundLedger() {
        Mockito.when(refundMapper.sumAll()).thenReturn(new BigDecimal("120.00"));
        Mockito.when(refundMapper.countAll()).thenReturn(3L);
        Mockito.when(statsMapper.salesTrend(any())).thenReturn(List.of());
        Mockito.when(statsMapper.refundTrend(any())).thenReturn(List.of());

        Analytics analytics = service.ofPlatform(new BigDecimal("500.00"), 5L);

        assertEquals(new BigDecimal("500.00"), analytics.paidAmount());
        assertEquals(new BigDecimal("380.00"), analytics.netAmount());
        assertEquals(3L, analytics.refundCount());
        assertEquals(List.of(), analytics.topProducts());
        assertEquals(7, analytics.salesTrend().stream().map(DailyStat::day).distinct().count());
    }
}
