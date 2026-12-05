package io.github.xiaowuiot.vehicle;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * vehicle-hub 入口。各模块的组件都在 {@code io.github.xiaowuiot.vehicle} 下，按 {@code vh.roles} 条件装配。
 */
@EnableScheduling
@ConfigurationPropertiesScan
@SpringBootApplication
public class VehicleHubApplication {

    public static void main(String[] args) {
        SpringApplication.run(VehicleHubApplication.class, args);
    }
}
