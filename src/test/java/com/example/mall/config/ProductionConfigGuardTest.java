package com.example.mall.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionConfigGuardTest {

    private static MockEnvironment prodEnvironment() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        return environment;
    }

    @Test
    void prodProfileRejectsMissingSecrets() {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new ProductionConfigGuard(prodEnvironment()).afterPropertiesSet());
        assertTrue(exception.getMessage().contains("JWT_SECRET"));
        assertTrue(exception.getMessage().contains("PAYMENT_CALLBACK_SECRET"));
        assertTrue(exception.getMessage().contains("MYSQL_PASSWORD"));
    }

    @Test
    void prodProfileRejectsDevelopmentDefaults() {
        MockEnvironment environment = prodEnvironment();
        environment.setProperty("mall.jwt.secret", ProductionConfigGuard.DEV_JWT_SECRET);
        environment.setProperty("mall.payment.callback-secret", "callback-secret-value");
        environment.setProperty("spring.datasource.password", "strong-password");
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new ProductionConfigGuard(environment).afterPropertiesSet());
        assertTrue(exception.getMessage().contains("JWT_SECRET"));
    }

    @Test
    void prodProfileRejectsShortSecret() {
        MockEnvironment environment = prodEnvironment();
        environment.setProperty("mall.jwt.secret", "too-short");
        environment.setProperty("mall.payment.callback-secret", "callback-secret-value");
        environment.setProperty("spring.datasource.password", "strong-password");
        assertThrows(IllegalStateException.class, () -> new ProductionConfigGuard(environment).afterPropertiesSet());
    }

    @Test
    void prodProfileAcceptsStrongConfiguration() {
        MockEnvironment environment = prodEnvironment();
        environment.setProperty("mall.jwt.secret", "a-very-long-production-jwt-secret-value-1234567890");
        environment.setProperty("mall.payment.callback-secret", "callback-secret-value");
        environment.setProperty("spring.datasource.password", "strong-password");
        assertDoesNotThrow(() -> new ProductionConfigGuard(environment).afterPropertiesSet());
    }

    @Test
    void prodProfileRejectsMockPaymentSwitch() {
        MockEnvironment environment = prodEnvironment();
        environment.setProperty("mall.jwt.secret", "a-very-long-production-jwt-secret-value-1234567890");
        environment.setProperty("mall.payment.callback-secret", "callback-secret-value");
        environment.setProperty("spring.datasource.password", "strong-password");
        environment.setProperty("mall.payment.mock-enabled", "true");
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> new ProductionConfigGuard(environment).afterPropertiesSet());
        assertTrue(exception.getMessage().contains("PAYMENT_MOCK_ENABLED"));
    }

    @Test
    void developmentProfileKeepsWorkingDefaults() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("mall.jwt.secret", ProductionConfigGuard.DEV_JWT_SECRET);
        environment.setProperty("spring.datasource.password", "root");
        assertDoesNotThrow(() -> new ProductionConfigGuard(environment).afterPropertiesSet());
    }
}
