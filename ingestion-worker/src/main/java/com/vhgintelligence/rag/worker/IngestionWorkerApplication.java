package com.vhgintelligence.rag.worker;

import com.vhgintelligence.rag.config.S3StorageConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Import;

@SpringBootApplication(scanBasePackages = {
        "com.vhgintelligence.rag.worker",
        "com.vhgintelligence.rag.persistence",
        "com.vhgintelligence.rag.storage"
})
@ConfigurationPropertiesScan("com.vhgintelligence.rag.worker")
@Import(S3StorageConfiguration.class)
public class IngestionWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(IngestionWorkerApplication.class, args);
    }
}
