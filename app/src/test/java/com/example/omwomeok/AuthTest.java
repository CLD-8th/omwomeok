package com.example.omwomeok;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.example.omwomeok.user.UserRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    UserRepository users;
    @Autowired
    PasswordEncoder passwordEncoder;

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static String json(String email, String password, String name) {
        return "{\"email\":\"%s\",\"password\":\"%s\",\"name\":\"%s\"}".formatted(email, password, name);
    }

    private String loginToken(String email, String password) throws Exception {
        String body = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"accessToken\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void signupCreatesCustomerWithoutExposingPassword() throws Exception {
        String email = uniqueEmail();
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "password123", "홍길동")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void signupRejectsDuplicateEmailIgnoringCase() throws Exception {
        String email = uniqueEmail();
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "password123", "첫째")))
                .andExpect(status().isCreated());
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json(email.toUpperCase(), "password123", "둘째")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    }

    @Test
    void signupValidatesInput() throws Exception {
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json("not-an-email", "short", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fields.email").exists())
                .andExpect(jsonPath("$.fields.password").exists())
                .andExpect(jsonPath("$.fields.name").exists());
    }

    @Test
    void loginReturnsTokenAndWrongPasswordIsRejected() throws Exception {
        String email = uniqueEmail();
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json(email, "password123", "홍길동")))
                .andExpect(status().isCreated());

        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"password123\"}".formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"wrong-password\"}".formatted(email)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void rolesDecideWhoCanUseOwnerAndAdminPaths() throws Exception {
        String customer = uniqueEmail();
        mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content(json(customer, "password123", "고객"))).andExpect(status().isCreated());
        String customerToken = loginToken(customer, "password123");

        String owner = uniqueEmail();
        users.save(new User(owner, passwordEncoder.encode("password123"), "사장", Role.OWNER));
        String ownerToken = loginToken(owner, "password123");

        // 고객 토큰으로는 사장 · 관리자 경로에 못 들어감
        mvc.perform(get("/owner/reservations").header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/restaurants").header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // 토큰이 없거나 깨졌으면 401
        mvc.perform(get("/owner/reservations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/owner/reservations").header("Authorization", "Bearer broken.token.value"))
                .andExpect(status().isUnauthorized());
    }
}
