package com.alimkinpark.remit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RemitServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RemitServiceApplication.class, args);
    }
}
