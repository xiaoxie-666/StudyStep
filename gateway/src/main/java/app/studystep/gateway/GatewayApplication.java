package app.studystep.gateway;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@SpringBootApplication
public class GatewayApplication {
    private static final Pattern CLAIM = Pattern.compile("/api/coupon-activities/[0-9]+/claims/?");

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    RouteLocator routes(RouteLocatorBuilder builder,
                        @Value("${studystep.gateway.exam-uri}") String exam,
                        @Value("${studystep.gateway.course-uri}") String courses) {
        return builder.routes()
                .route("courses", route -> route.order(0)
                        .path("/api/courses", "/api/courses/**", "/api/coupon-activities/**",
                                "/api/my-coupons", "/api/my-coupons/**", "/api/admin/learning/**").uri(courses))
                .route("exams", route -> route.order(10).path("/api/**")
                        .filters(filters -> filters.preserveHostHeader()).uri(exam))
                .build();
    }

    @Bean
    GlobalFilter requestFilter(@Value("${studystep.gateway.claims-per-second}") int limit) {
        if (limit < 1) throw new IllegalArgumentException("CLAIMS_PER_SECOND must be positive");
        var permits = new ClaimLimit(limit);
        return (exchange, chain) -> {
            String id = UUID.randomUUID().toString();
            exchange.getResponse().getHeaders().set("X-Request-Id", id);
            if (exchange.getRequest().getMethod() == HttpMethod.POST
                    && CLAIM.matcher(exchange.getRequest().getPath().value()).matches()
                    && !permits.allow()) {
                return tooManyRequests(exchange);
            }
            return chain.filter(exchange.mutate().request(request -> request.headers(headers -> {
                headers.set("X-Request-Id", id);
                headers.remove("X-StudyStep-Internal");
            })).build());
        };
    }

    private Mono<Void> tooManyRequests(ServerWebExchange exchange) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().set("Retry-After", "1");
        response.getHeaders().setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        byte[] json = "{\"code\":429,\"message\":\"请求较多，请稍后重试\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json)));
    }

    private static final class ClaimLimit {
        private final int limit;
        private long second = Long.MIN_VALUE;
        private int count;

        ClaimLimit(int limit) {
            this.limit = limit;
        }

        synchronized boolean allow() {
            long current = Math.floorDiv(System.nanoTime(), 1_000_000_000L);
            if (current != second) {
                second = current;
                count = 0;
            }
            if (count >= limit) return false;
            count++;
            return true;
        }
    }
}
