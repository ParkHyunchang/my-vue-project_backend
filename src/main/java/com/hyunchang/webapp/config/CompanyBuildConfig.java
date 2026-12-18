package com.hyunchang.webapp.config;

import java.util.concurrent.*;
import org.springframework.context.annotation.*;

@Configuration
public class CompanyBuildConfig {
    @Bean(destroyMethod = "shutdownNow")
    public ExecutorService companyBuildExecutor() {
        return Executors.newSingleThreadExecutor(
                r -> {
                    var thread = new Thread(r, "company-build");
                    thread.setDaemon(true);
                    return thread;
                });
    }
}
