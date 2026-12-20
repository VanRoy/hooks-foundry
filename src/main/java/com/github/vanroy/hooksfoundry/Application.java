package com.github.vanroy.hooksfoundry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories;

@SpringBootApplication(exclude = { KafkaAutoConfiguration.class })
@EnableJdbcRepositories(considerNestedRepositories = true)
public class Application {

    static void main(String[] args) {
        defaultJavaHome();
        SpringApplication.run(Application.class, args);
    }

    /**
     * A native image has no {@code java.home}, and the Azure SDK's JDK HTTP client fails when it is not set
     * (it looks for {@code conf/net.properties} under it, and copes with a missing file). The directory of the
     * executable stands in for it.
     */
    static void defaultJavaHome() {
        if (System.getProperty("java.home") == null) {
            String home = ProcessHandle.current().info().command()
                    .map(command -> java.nio.file.Path.of(command).toAbsolutePath().getParent())
                    .map(String::valueOf)
                    .orElse("/");
            System.setProperty("java.home", home);
        }
    }
}
