package io.github.reqhelme.examples.downstream;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Simulated external APIs on port 8081 (and a raw fault socket on 8082). */
@SpringBootApplication
public class DownstreamApplication {

    /** Own config file name, so both example apps can share one classpath in the end-to-end tests. */
    public static final String CONFIG_NAME = "spring.config.name=downstream";

    public static void main(String[] args) {
        start(args);
    }

    public static ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(DownstreamApplication.class).properties(CONFIG_NAME).run(args);
    }
}
