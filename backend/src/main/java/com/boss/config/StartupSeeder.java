package com.boss.config;

import com.boss.auth.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class StartupSeeder implements CommandLineRunner {

    private final AuthService authService;

    @Override
    public void run(String... args) {
        authService.seedUsers();
    }
}
