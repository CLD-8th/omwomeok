package com.example.omwomeok.auth;

import com.example.omwomeok.user.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record SignupRequest(
            @NotBlank @Email @Size(max = 100) String email,
            // BCrypt 는 72바이트까지만 읽으므로 상한을 둠
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(max = 50) String name) {
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    public record SignupResponse(Long id, String email, String name, Role role) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresIn, Role role) {
    }
}
