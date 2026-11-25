package com.example.mall.service;

import com.example.mall.entity.AuditLog;
import com.example.mall.mapper.AuditLogMapper;
import com.example.mall.vo.AuditChainReport;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class AuditServiceTest {
    private AuditLogMapper mapper;
    private AuditService service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AuditLog.class);
    }

    @BeforeEach
    void setUp() {
        mapper = Mockito.mock(AuditLogMapper.class);
        service = new AuditService(mapper);
        AtomicLong seq = new AtomicLong();
        // 用可变变量模拟数据库链头：每插入一条，链头同步前进
        String[] head = {""};
        Mockito.when(mapper.lockHead()).thenAnswer(invocation -> head[0]);
        Mockito.doAnswer(invocation -> {
            AuditLog entry = invocation.getArgument(0);
            entry.setId(seq.incrementAndGet());
            head[0] = entry.getHash();
            return 1;
        }).when(mapper).insert(any(AuditLog.class));
    }

    private List<AuditLog> writeTwoAndCapture() {
        service.record(1L, "ADMIN", "PRODUCT_AUDIT", "PRODUCT", "9", "status=1");
        service.record(1L, "ADMIN", "USER_STATUS_UPDATE", "USER", "3", "status=0");
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        Mockito.verify(mapper, Mockito.times(2)).insert(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void recordChainsPreviousHashAndAdvancesHead() {
        List<AuditLog> rows = writeTwoAndCapture();
        assertEquals("", rows.get(0).getPrevHash());
        assertEquals(rows.get(0).getHash(), rows.get(1).getPrevHash());
        assertEquals(64, rows.get(0).getHash().length());
        Mockito.verify(mapper).updateHead(rows.get(1).getHash(), 2L);
    }

    @Test
    void verifyPassesForIntactChain() {
        List<AuditLog> rows = writeTwoAndCapture();
        Mockito.doReturn(rows).when(mapper).selectList(any());
        Mockito.when(mapper.currentHead()).thenReturn(rows.get(1).getHash());

        AuditChainReport report = service.verifyChain();

        assertTrue(report.valid());
        assertEquals(2, report.total());
        assertEquals("校验通过", report.message());
    }

    @Test
    void verifyDetectsTamperedDetail() {
        List<AuditLog> rows = writeTwoAndCapture();
        rows.get(0).setDetail("status=0");
        Mockito.doReturn(rows).when(mapper).selectList(any());

        AuditChainReport report = service.verifyChain();

        assertFalse(report.valid());
        assertEquals(1L, report.brokenId());
        assertTrue(report.message().contains("摘要不符"));
    }

    @Test
    void verifyDetectsBrokenLink() {
        List<AuditLog> rows = writeTwoAndCapture();
        rows.get(1).setPrevHash("ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff");
        Mockito.doReturn(rows).when(mapper).selectList(any());

        AuditChainReport report = service.verifyChain();

        assertFalse(report.valid());
        assertEquals(2L, report.brokenId());
        assertTrue(report.message().contains("链接断裂"));
    }

    @Test
    void verifyDetectsHeadMismatch() {
        List<AuditLog> rows = writeTwoAndCapture();
        Mockito.doReturn(rows).when(mapper).selectList(any());
        Mockito.when(mapper.currentHead()).thenReturn("deadbeef");

        AuditChainReport report = service.verifyChain();

        assertFalse(report.valid());
        assertEquals(2L, report.brokenId());
        assertTrue(report.message().contains("链头不一致"));
    }

    @Test
    void auditFailureDoesNotBreakBusinessFlow() {
        Mockito.when(mapper.lockHead()).thenThrow(new RuntimeException("db down"));
        service.record(1L, "ADMIN", "PRODUCT_AUDIT", "PRODUCT", "9", "status=1");
        // 不抛异常即视为通过：审计异常只记录日志
        assertNotNull(service);
    }
}
