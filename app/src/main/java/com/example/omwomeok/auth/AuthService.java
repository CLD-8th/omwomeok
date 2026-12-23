package com.example.omwomeok.auth;

import com.example.omwomeok.auth.AuthDtos.LoginRequest;
import com.example.omwomeok.auth.AuthDtos.SignupRequest;
import com.example.omwomeok.auth.AuthDtos.SignupResponse;
import com.example.omwomeok.auth.AuthDtos.TokenResponse;
import com.example.omwomeok.common.ApiException;
import com.example.omwomeok.config.JwtProperties;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.example.omwomeok.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private static final String ISSUER = "omwomeok-api";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final JwtProperties jwtProperties;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
            JwtProperties jwtProperties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.jwtProperties = jwtProperties;
    }

    /** FR-19 : 가입은 고객 계정만 만듦. 사장 · 관리자 계정은 미리 만들어 둔다. */
    public SignupResponse signup(SignupRequest request) {
        String email = normalize(request.email());
        if (users.existsByEmail(email)) {
            throw emailTaken();
        }
        try {
            User saved = users.saveAndFlush(
                    new User(email, passwordEncoder.encode(request.password()), request.name().trim(), Role.CUSTOMER));
            return new SignupResponse(saved.getId(), saved.getEmail(), saved.getName(), saved.getRole());
        } catch (DataIntegrityViolationException e) {
            // 동시에 같은 이메일로 가입한 경우 (유니크 제약이 막음)
            throw emailTaken();
        }
    }

    /** FR-09 : 이메일 · 비밀번호가 맞으면 JWT 를 돌려줌. 어느 쪽이 틀렸는지는 알려 주지 않음. */
    public TokenResponse login(LoginRequest request) {
        User user = users.findByEmail(normalize(request.email()))
                .filter(u -> passwordEncoder.matches(request.password(), u.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
                        "이메일 또는 비밀번호가 올바르지 않습니다."));
        return new TokenResponse(issueToken(user), "Bearer", Duration.ofMinutes(jwtProperties.ttlMinutes()).toSeconds(),
                user.getRole());
    }

    private String issueToken(User user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(jwtProperties.ttlMinutes())))
                .subject(String.valueOf(user.getId()))
                .claim("role", user.getRole().name())
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "이미 가입된 이메일입니다.");
    }
}
