package dev.owlwatch.shared;

import org.springframework.context.annotation.*;
import java.time.Clock;

@Configuration
public class RuntimeConfiguration {
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
