package com.github.vanroy.hooksfoundry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories;

@SpringBootApplication(exclude = { KafkaAutoConfiguration.class })
@EnableJdbcRepositories(considerNestedRepositories = true)
public class Application {

    static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
