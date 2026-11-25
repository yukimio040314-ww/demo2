package com.example.mall.security;

import com.example.mall.controller.SellerController;
import com.example.mall.config.WebConfig;
import com.example.mall.entity.User;
import com.example.mall.mapper.UserMapper;
import com.example.mall.service.CouponService;
import com.example.mall.service.ReviewService;
import com.example.mall.service.SellerService;
import com.example.mall.vo.SellerDashboard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 鉴权链路集成测试（T1.5）：拦截器、JWT 与角色校验走真实组件，只把数据层与服务层替换为桩。
 *
 * <p>覆盖未登录、角色不符、账号停用、令牌吊销、签名篡改、令牌过期、伪造角色七类入口。</p>
 */
@WebMvcTest(controllers = SellerController.class)
@Import({WebConfig.class, AuthInterceptor.class, JwtUtil.class})
@TestPropertySource(properties = {
        "mall.jwt.secret=integration-test-secret-key-0123456789",
        "mall.jwt.expire-seconds=3600"
})
class AuthInterceptorIntegrationTest {
    private static final String SECRET = "integration-test-secret-key-0123456789";
    private static final String PATH = "/api/seller/dashboard";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtil jwtUtil;
    @MockBean private TokenBlacklistService blacklistService;
    @MockBean private UserMapper userMapper;
    @MockBean private SellerService sellerService;
    @MockBean private CouponService couponService;
    @MockBean private ReviewService reviewService;

    @BeforeEach
    void setUp() {
        Mockito.when(sellerService.dashboard(2L)).thenReturn(new SellerDashboard(0, 0, 0, 0, null));
    }

    @Test
    void rejectsRequestWithoutToken() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void rejectsTamperedSignature() throws Exception {
        String token = jwtUtil.createToken(new LoginUser(2L, "seller", "SELLER"));
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token + "x"))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        // 负有效期生成一个立刻过期的令牌，验证不是"永不过期"
        String expired = new JwtUtil(SECRET, -10).createToken(new LoginUser(2L, "seller", "SELLER"));
        stubUser(2L, "SELLER", 1);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + expired))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void rejectsRevokedToken() throws Exception {
        String token = jwtUtil.createToken(new LoginUser(2L, "seller", "SELLER"));
        stubUser(2L, "SELLER", 1);
        Mockito.when(blacklistService.isRevoked(Mockito.anyString())).thenReturn(true);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void rejectsDisabledAccount() throws Exception {
        String token = jwtUtil.createToken(new LoginUser(2L, "seller", "SELLER"));
        stubUser(2L, "SELLER", 0);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void rejectsBuyerOnSellerEndpoint() throws Exception {
        String token = jwtUtil.createToken(new LoginUser(1L, "buyer", "BUYER"));
        stubUser(1L, "BUYER", 1);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void ignoresRoleClaimInTokenAndTrustsDatabase() throws Exception {
        // 令牌自称 ADMIN，但库里是 BUYER：角色以数据库为准，越权声明无效
        String token = jwtUtil.createToken(new LoginUser(1L, "buyer", "ADMIN"));
        stubUser(1L, "BUYER", 1);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void allowsSellerWithValidToken() throws Exception {
        String token = jwtUtil.createToken(new LoginUser(2L, "seller", "SELLER"));
        stubUser(2L, "SELLER", 1);
        mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    private void stubUser(Long id, String role, int status) {
        User user = new User();
        user.setId(id);
        user.setUsername("demo-" + id);
        user.setRole(role);
        user.setStatus(status);
        Mockito.when(userMapper.selectById(id)).thenReturn(user);
    }
}
