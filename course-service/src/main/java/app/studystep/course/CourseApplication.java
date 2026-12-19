package app.studystep.course;

import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CourseApplication {
    public static void main(String[] args) {
        SpringApplication.run(CourseApplication.class, args);
    }

    @Bean
    ApplicationRunner repairDemoCourses(DataSource dataSource) {
        return args -> {
            var patch = new ResourceDatabasePopulator(new ClassPathResource("demo-course-repair.sql"));
            patch.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
            patch.execute(dataSource);
        };
    }

    @Bean(destroyMethod = "shutdown")
    RedissonClient cacheLocks(@Value("${spring.data.redis.host}") String host,
                              @Value("${spring.data.redis.port}") int port) {
        Config config = new Config();
        config.setLazyInitialization(true);
        config.useSingleServer().setAddress("redis://" + host + ":" + port)
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(8)
                .setTimeout(300).setConnectTimeout(500).setRetryAttempts(0);
        return Redisson.create(config);
    }
}
