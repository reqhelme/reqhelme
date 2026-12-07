package io.github.reqhelme.examples.demo;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** ReqHelme consumer on port 8080; expects the downstream test service on 8081. */
@SpringBootApplication
public class DemoApplication {

    /** Own config file name, so both example apps can share one classpath in the end-to-end tests. */
    public static final String CONFIG_NAME = "spring.config.name=demo";

    public static void main(String[] args) {
        start(args);
    }

    public static ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(DemoApplication.class).properties(CONFIG_NAME).run(args);
    }
}
