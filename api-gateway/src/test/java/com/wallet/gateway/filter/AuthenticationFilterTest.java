package com.wallet.gateway.filter;

import com.wallet.gateway.util.JwtUtil;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationFilterTest {

    private static final String SECRET_BASE64 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private AuthenticationFilter filter;
    private GatewayFilter gatewayFilter;

    @BeforeEach
    void setUp() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "SECRET", SECRET_BASE64);

        filter = new AuthenticationFilter();
        ReflectionTestUtils.setField(filter, "validator", new RouteValidator());
        ReflectionTestUtils.setField(filter, "jwtUtil", jwtUtil);

        gatewayFilter = filter.apply(new AuthenticationFilter.Config());
    }

    private String createToken(Map<String, Object> claims) {
        Key key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET_BASE64));
        return Jwts.builder()
                .setClaims(claims)
                .setSubject("alice")
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    @Test
    void overwritesSpoofedLoggedInUserHeaderWithJwtUserId() {
        String token = createToken(Map.of("userId", 42L));
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/transactions/transfer")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("loggedInUser", "999")
                .header("loggedinuser", "888")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            forwarded.set(ex);
            return Mono.empty();
        };

        gatewayFilter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        List<String> values = forwarded.get().getRequest().getHeaders().get("loggedInUser");
        assertEquals(List.of("42"), values);
    }

    @Test
    void setsLoggedInUserHeaderFromJwtWhenAbsent() {
        String token = createToken(Map.of("userId", 7L));
        MockServerHttpRequest request = MockServerHttpRequest
                .get("/wallets/7")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            forwarded.set(ex);
            return Mono.empty();
        };

        gatewayFilter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertEquals("7", forwarded.get().getRequest().getHeaders().getFirst("loggedInUser"));
    }

    @Test
    void rejectsTokenMissingUserIdClaim() {
        String token = createToken(Map.of());
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/transactions/transfer")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("loggedInUser", "999")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Should not reach chain"));

        assertThrows(RuntimeException.class, () -> gatewayFilter.filter(exchange, chain));
    }

    @Test
    void rejectsMissingAuthorizationHeader() {
        MockServerHttpRequest request = MockServerHttpRequest
                .post("/transactions/transfer")
                .header("loggedInUser", "999")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Should not reach chain"));

        assertThrows(RuntimeException.class, () -> gatewayFilter.filter(exchange, chain));
    }
}
