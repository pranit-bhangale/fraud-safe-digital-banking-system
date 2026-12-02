package com.banking.mcp;

import com.banking.mcp.properties.BackendProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(BackendProperties.class)
public class BankMcpApplication {

    static void main(String[] args) {
        SpringApplication.run(BankMcpApplication.class, args);
    }

}
