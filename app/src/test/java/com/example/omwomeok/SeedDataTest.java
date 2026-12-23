package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.RestaurantRepository;
import com.example.omwomeok.restaurant.SlotRepository;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 시험용 데이터가 채워지고, 채워진 계정으로 로그인 · 조회가 되는지 (다른 테스트와 DB 를 따로 씀). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:seedtest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.seed.enabled=true",
        "app.seed.password=seed-password-1"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SeedDataTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    RestaurantRepository restaurants;
    @Autowired
    SlotRepository slots;

    @Test
    void seedCreatesRestaurantsSlotsAndLoginAccounts() throws Exception {
        assertThat(restaurants.count()).isEqualTo(3);
        // 식당 3곳 × 15일 × 10칸 (11~20시 시작)
        assertThat(slots.count()).isEqualTo(3 * 15 * 10);

        for (String email : new String[] {"admin@example.com", "owner1@example.com", "owner2@example.com",
                "customer@example.com"}) {
            mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"%s\",\"password\":\"seed-password-1\"}".formatted(email)))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/restaurants").param("category", "한식"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        Long id = restaurants.findAll().get(0).getId();
        mvc.perform(get("/restaurants/%d/slots".formatted(id)).param("date", LocalDate.now().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(10));
    }
}
