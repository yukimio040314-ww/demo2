package com.example.mall.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * 生产环境启动校验：prod profile 下缺少或沿用开发默认密钥时直接失败，避免带病上线。
 * 只校验来源与形态，不输出任何密钥内容；开发环境（默认 profile）不生效。
 */
@Component
public class ProductionConfigGuard implements InitializingBean {
    static final String DEV_JWT_SECRET = "change-this-secret-to-at-least-32-characters";
    static final int MIN_JWT_SECRET_LENGTH = 32;

    private final Environment environment;

    public ProductionConfigGuard(Environment environment) { this.environment = environment; }

    @Override
    public void afterPropertiesSet() {
        if (!Arrays.asList(environment.getActiveProfiles()).contains("prod")) return;
        String jwtSecret = environment.getProperty("mall.jwt.secret", "");
        String paymentSecret = environment.getProperty("mall.payment.callback-secret", "");
        String dbPassword = environment.getProperty("spring.datasource.password", "");
        StringBuilder errors = new StringBuilder();
        if (jwtSecret.isBlank() || DEV_JWT_SECRET.equals(jwtSecret) || jwtSecret.length() < MIN_JWT_SECRET_LENGTH) {
            errors.append("- JWT_SECRET：必须通过环境变量注入，长度不少于 32 字符，且不得使用开发默认值\n");
        }
        if (paymentSecret.isBlank()) {
            errors.append("- PAYMENT_CALLBACK_SECRET：必须通过环境变量注入，否则支付回调不可用\n");
        }
        if (dbPassword.isBlank()) {
            errors.append("- MYSQL_PASSWORD：必须通过环境变量注入，禁止使用空口令或开发默认口令\n");
        }
        if (Boolean.TRUE.equals(environment.getProperty("mall.payment.mock-enabled", Boolean.class, Boolean.FALSE))) {
            errors.append("- PAYMENT_MOCK_ENABLED：生产环境必须为 false，模拟支付会让买家免付款直接置为已支付\n");
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("生产配置校验失败，请补齐以下环境变量后重启：\n" + errors);
        }
    }
}
