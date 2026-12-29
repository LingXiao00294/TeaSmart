package com.teasmart.config;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.teasmart.common.JwtUtil;
import com.teasmart.entity.User;
import com.teasmart.mapper.UserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class JwtSecurityTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private JwtUtil createJwtUtil(String secret) {
        return createJwtUtil(secret, new MockEnvironment());
    }

    private JwtUtil createJwtUtil(String secret, MockEnvironment environment) {
        JwtUtil jwtUtil = new JwtUtil(environment);
        ReflectionTestUtils.setField(jwtUtil, "secret", secret);
        ReflectionTestUtils.setField(jwtUtil, "expiration", 3600000L);
        return jwtUtil;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "teasmart-secret-key-at-least-32-chars-long-for-production",
            "teasmart-dev-only-secret-key-at-least-32-chars!!",
            "teasmart-default-secret-key-at-least-32-chars-long!!"
    })
    void productionRejectsPublishedSecrets(String secret) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod", "other");
        assertThatThrownBy(() -> createJwtUtil(secret, env).init())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
    }

    @Test
    @DisplayName("JwtUtil 在密钥为空或不足 32 字节时启动即失败")
    void jwtUtilFailsFastOnWeakOrBlankSecret() {
        assertThatThrownBy(() -> createJwtUtil("").init())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> createJwtUtil("too-short-secret").init())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("JwtUtil 签发与解析令牌包含 ver 版本声明")
    void jwtUtilRoundTripsTokenVersionClaim() {
        JwtUtil jwtUtil = createJwtUtil("0123456789abcdef0123456789abcdef");
        jwtUtil.init();

        String token = jwtUtil.generateToken(42L, "alice", "USER", 3);
        Claims claims = jwtUtil.parseToken(token);

        assertThat(claims.getSubject()).isEqualTo("42");
        assertThat(claims.get("username", String.class)).isEqualTo("alice");
        assertThat(claims.get("role", String.class)).isEqualTo("USER");
        assertThat(claims.get("ver", Number.class).intValue()).isEqualTo(3);
    }

    @Test
    @DisplayName("JwtAuthFilter 拒绝 token_version 已递增（改密后失效）的旧令牌")
    void jwtAuthFilterRejectsRevokedTokenVersion() throws Exception {
        JwtUtil jwtUtil = createJwtUtil("0123456789abcdef0123456789abcdef");
        jwtUtil.init();
        String oldToken = jwtUtil.generateToken(1L, "alice", "USER", 0);

        User dbUser = new User();
        dbUser.setId(1L);
        dbUser.setUsername("alice");
        dbUser.setRole("USER");
        dbUser.setTokenVersion(1);

        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectById(1L)).thenReturn(dbUser);

        JwtAuthFilter filter = new JwtAuthFilter(jwtUtil, userMapper);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + oldToken);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, resp, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(req, resp);
    }

    @Test
    @DisplayName("JwtAuthFilter 校验版本一致后使用数据库最新角色与用户名")
    void jwtAuthFilterUsesLatestDbRoleAndUsername() throws Exception {
        JwtUtil jwtUtil = createJwtUtil("0123456789abcdef0123456789abcdef");
        jwtUtil.init();
        String token = jwtUtil.generateToken(1L, "oldname", "USER", 2);

        User dbUser = new User();
        dbUser.setId(1L);
        dbUser.setUsername("newname");
        dbUser.setRole("ADMIN");
        dbUser.setTokenVersion(2);

        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectById(1L)).thenReturn(dbUser);

        JwtAuthFilter filter = new JwtAuthFilter(jwtUtil, userMapper);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, resp, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(1L);
        assertThat(auth.getDetails()).isEqualTo("newname");
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
    }

    @Test
    @DisplayName("AdminPasswordInitializer 检测到默认密码且配置了强密码时自动替换并递增 token_version")
    void adminPasswordInitializerRotatesDefaultPassword() {
        User admin = new User();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setPassword("$2b$defaultHash");

        UserMapper userMapper = mock(UserMapper.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(userMapper.selectOne(any())).thenReturn(admin);
        when(encoder.matches("123456", "$2b$defaultHash")).thenReturn(true);
        when(encoder.encode("StrongAdmin#2026")).thenReturn("$2b$strongHash");

        AdminPasswordInitializer initializer = new AdminPasswordInitializer(userMapper, encoder);
        ReflectionTestUtils.setField(initializer, "adminInitPassword", "StrongAdmin#2026");

        initializer.run(null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<User>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(userMapper).update(eq(null), captor.capture());
        assertThat(captor.getValue().getSqlSet()).contains("token_version = token_version + 1");
    }
}
