package io.github.bharath4980.approvals;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@SpringBootApplication
public class ApprovalsApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApprovalsApplication.class, args);
    }

    /** Injected wherever "now" matters, so tests can pin time if they need to. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
