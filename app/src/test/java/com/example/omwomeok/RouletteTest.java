package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.Restaurant;
import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.user.Role;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

/** FR-17 오늘 뭐 먹지 룰렛. 다른 테스트의 식당과 섞이지 않게 테스트마다 새 종류(category)를 씀. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RouletteTest extends ReservationTestSupport {

    private static final LocalDate TOMORROW = LocalDate.now().plusDays(1);

    private static String newCategory() {
        return "룰렛" + UUID.randomUUID().toString().substring(0, 8);
    }

    private Restaurant restaurant(String category) {
        return restaurants.save(new Restaurant("룰렛 식당 " + UUID.randomUUID(), category, "서울시 가상구 2", null,
                LocalTime.of(11, 0), LocalTime.of(21, 0), newUser(Role.OWNER).getId()));
    }

    private Slot slot(Restaurant r, LocalDate date, int hour, int capacity) {
        return slots.save(new Slot(r.getId(), date, LocalTime.of(hour, 0), capacity));
    }

    @Test
    void picksOnlyRestaurantsWithSeatsLeftAndReturnsTheirSlots() throws Exception {
        String category = newCategory();
        Restaurant open = restaurant(category);
        Slot s12 = slot(open, TOMORROW, 12, 2);
        Slot s18 = slot(open, TOMORROW, 18, 2);
        // 자리가 다 찬 식당 · 다른 날만 연 식당 · 다른 종류 식당은 나오지 않음
        Restaurant full = restaurant(category);
        Slot fullSlot = slot(full, TOMORROW, 12, 1);
        reserve(token(newUser(Role.CUSTOMER)), fullSlot.getId());
        slot(restaurant(category), TOMORROW.plusDays(1), 12, 2);
        slot(restaurant(newCategory()), TOMORROW, 12, 2);

        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/roulette").param("category", category).param("date", TOMORROW.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.restaurant.id").value(open.getId()))
                    .andExpect(jsonPath("$.date").value(TOMORROW.toString()))
                    .andExpect(jsonPath("$.slots.length()").value(2))
                    .andExpect(jsonPath("$.slots[0].id").value(s12.getId()))
                    .andExpect(jsonPath("$.slots[1].id").value(s18.getId()));
        }
    }

    @Test
    void resultLeadsStraightToHold() throws Exception {
        String category = newCategory();
        slot(restaurant(category), TOMORROW, 19, 1);
        String body = mvc.perform(get("/roulette").param("category", category).param("date", TOMORROW.toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long slotId = idOf(body, "$.slots[0].id");
        mvc.perform(post("/reservations/hold").header("Authorization", token(newUser(Role.CUSTOMER)))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(slotId)))
                .andExpect(status().isCreated());
        // 마지막 자리를 잡았으니 이제 후보가 없음
        mvc.perform(get("/roulette").param("category", category).param("date", TOMORROW.toString()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NO_CANDIDATE"));
    }

    @Test
    void picksRandomlyAmongCandidates() throws Exception {
        String category = newCategory();
        Restaurant a = restaurant(category);
        Restaurant b = restaurant(category);
        slot(a, TOMORROW, 12, 5);
        slot(b, TOMORROW, 12, 5);
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < 40 && seen.size() < 2; i++) {
            String body = mvc.perform(get("/roulette").param("category", category).param("date", TOMORROW.toString()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            seen.add(idOf(body, "$.restaurant.id"));
        }
        assertThat(seen).containsExactlyInAnyOrder(a.getId(), b.getId());
    }

    @Test
    void todayExcludesSlotsThatAlreadyStarted() throws Exception {
        String category = newCategory();
        // 오늘 0시 슬롯은 이미 지남 (자정 직후에 돌아도 0시 정각은 지난 시간)
        slot(restaurant(category), LocalDate.now(), 0, 3);
        mvc.perform(get("/roulette").param("category", category))
                .andExpect(status().isNotFound());
    }

    @Test
    void dateMustBeInBookingWindowAndNoLoginNeeded() throws Exception {
        mvc.perform(get("/roulette").param("date", LocalDate.now().minusDays(1).toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("DATE_OUT_OF_RANGE"));
        mvc.perform(get("/roulette").param("date", LocalDate.now().plusDays(15).toString()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/roulette").param("date", "not-a-date")).andExpect(status().isBadRequest());
        mvc.perform(get("/roulette").param("category", newCategory())).andExpect(status().isNotFound());
    }
}
