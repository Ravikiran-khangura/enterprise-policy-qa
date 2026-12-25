package com.enterprise.policyqa;

import com.enterprise.policyqa.config.PolicyQaProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
@EnableConfigurationProperties(PolicyQaProperties.class)
public class PolicyQaApplication {

    public static void main(String[] args) {
        SpringApplication.run(PolicyQaApplication.class, args);
    }
}
