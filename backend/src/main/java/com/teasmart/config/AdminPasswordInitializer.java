package com.teasmart.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.teasmart.entity.User;
import com.teasmart.mapper.UserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class AdminPasswordInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminPasswordInitializer.class);
    private static final String DEFAULT_ADMIN_PASSWORD = "123456";

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.admin-init-password:}")
    private String adminInitPassword;

    public AdminPasswordInitializer(UserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        User admin = userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getUsername, "admin"));
        if (admin == null || admin.getPassword() == null) {
            return;
        }
        if (!passwordEncoder.matches(DEFAULT_ADMIN_PASSWORD, admin.getPassword())) {
            return;
        }

        if (adminInitPassword != null && !adminInitPassword.isBlank()) {
            if (adminInitPassword.length() < 6) {
                log.warn("环境变量 ADMIN_INIT_PASSWORD 长度不足 6 位，已忽略；管理员账号 admin 仍在使用默认密码，请尽快修改！");
                return;
            }
            if (DEFAULT_ADMIN_PASSWORD.equals(adminInitPassword)) {
                log.warn("环境变量 ADMIN_INIT_PASSWORD 仍为默认密码 123456，请配置强密码！");
                return;
            }
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, admin.getId())
                    .set(User::getPassword, passwordEncoder.encode(adminInitPassword))
                    .set(User::getUpdatedAt, LocalDateTime.now())
                    .setSql("token_version = token_version + 1"));
            log.info("已根据 ADMIN_INIT_PASSWORD 自动更新默认管理员 admin 密码并失效旧令牌");
        } else {
            log.warn("安全警告：默认管理员账号 admin 仍在使用初始弱密码 123456，请立即修改密码或配置 ADMIN_INIT_PASSWORD 环境变量！");
        }
    }
}
