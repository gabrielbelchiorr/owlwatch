package dev.owlwatch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OwlwatchApplication {
    public static void main(String[] args) {
        SpringApplication.run(OwlwatchApplication.class, args);
    }
}
