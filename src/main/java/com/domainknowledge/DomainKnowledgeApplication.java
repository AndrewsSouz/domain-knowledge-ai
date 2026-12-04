package com.domainknowledge;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Sobe a aplicação. O {@code @ConfigurationPropertiesScan} registra todo
 * record com {@code @ConfigurationProperties} do projeto ({@code StorageProperties},
 * {@code IndexingProperties}...), sem uma classe de configuração por pacote só
 * pra isso.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class DomainKnowledgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(DomainKnowledgeApplication.class, args);
    }
}
