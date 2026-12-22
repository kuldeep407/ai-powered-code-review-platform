package com.example.codereview.config;

import com.example.codereview.entity.User;
import com.example.codereview.enums.RoleType;
import com.example.codereview.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Optional user bootstrapper (disabled by default in production).
 * Enable via APP_SEED_USERS_ENABLED=true only for local evaluation.
 * Never seeds fake GitHub tokens, mock repositories, or fake code reviews.
 */
@Component
@ConditionalOnProperty(name = "app.seed-users.enabled", havingValue = "true")
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (userRepository.count() > 0) {
            log.info("Users table already populated, skipping user bootstrap.");
            return;
        }

        User admin = new User();
        admin.setName("Admin Engineer");
        admin.setEmail("admin@codereview.ai");
        admin.setPassword(passwordEncoder.encode("admin123"));
        admin.setRole(RoleType.ADMIN);
        userRepository.save(admin);

        User dev = new User();
        dev.setName("Alex Developer");
        dev.setEmail("developer@codereview.ai");
        dev.setPassword(passwordEncoder.encode("dev123"));
        dev.setRole(RoleType.DEVELOPER);
        userRepository.save(dev);

        log.info("Bootstrapped initial local evaluation user accounts (no mock GitHub/AI data created).");
    }
}
