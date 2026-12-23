package com.example.omwomeok.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // 토큰(Authorization 헤더) 방식이라 세션과 CSRF 를 쓰지 않음
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        // ALB 헬스체크 · 전환 시연 · 로그인 · 가입은 토큰 없이 열림
                        .requestMatchers("/health", "/version", "/auth/signup", "/auth/login").permitAll()
                        // 지표(8081) 는 별도 포트라 클러스터 밖으로 나가지 않음
                        .requestMatchers("/actuator/**").permitAll()
                        // 식당 · 슬롯 · 리뷰 조회는 로그인 없이 볼 수 있음 (고객이 둘러보기)
                        .requestMatchers(HttpMethod.GET, "/restaurants", "/restaurants/**").permitAll()
                        // 룰렛은 둘러보기라 로그인 없이 (결과에서 자리 잡기는 고객 로그인 필요) · FR-17
                        .requestMatchers(HttpMethod.GET, "/roulette").permitAll()
                        // 예약하기 · 내 예약 · 후기 쓰기는 고객만 (사장 · 관리자는 예약하지 않음)
                        .requestMatchers("/reservations/**", "/me/**", "/reviews", "/reviews/**").hasRole("CUSTOMER")
                        .requestMatchers("/owner/**").hasRole("OWNER")
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(Customizer.withDefaults());
        return http.build();
    }

    /** 토큰의 role 값(CUSTOMER · OWNER · ADMIN)을 ROLE_ 권한으로 바꿈. */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
