package com.yeogong.demo.config.batch;

import org.springframework.batch.core.configuration.annotation.EnableBatchProcessing;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableBatchProcessing(tablePrefix ="batch_")
public class BatchTotalConfig {
}
