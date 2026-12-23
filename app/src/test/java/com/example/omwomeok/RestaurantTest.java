package com.example.omwomeok;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.example.omwomeok.user.UserRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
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
class RestaurantTest {

    private static final String PASSWORD = "password123";

    @Autowired
    MockMvc mvc;
    @Autowired
    UserRepository users;
    @Autowired
    PasswordEncoder passwordEncoder;

    private User newUser(Role role) {
        return users.save(new User("u-" + UUID.randomUUID() + "@example.com", passwordEncoder.encode(PASSWORD),
                role.name(), role));
    }

    private String token(User user) throws Exception {
        String body = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(user.getEmail(), PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }

    private static String restaurantJson(String name, String category, long ownerId) {
        return ("{\"name\":\"%s\",\"category\":\"%s\",\"address\":\"서울시 가상구 1\",\"openTime\":\"11:00\","
                + "\"closeTime\":\"21:00\",\"ownerId\":%d}").formatted(name, category, ownerId);
    }

    private long createRestaurant(String adminToken, String name, String category, long ownerId) throws Exception {
        String body = mvc.perform(post("/admin/restaurants").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantJson(name, category, ownerId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(ownerId))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static String slotJson(LocalDate date, String time, int capacity) {
        return "{\"date\":\"%s\",\"startTime\":\"%s\",\"capacity\":%d}".formatted(date, time, capacity);
    }

    @Test
    void adminRegistersRestaurantLinkedToOwner() throws Exception {
        String admin = token(newUser(Role.ADMIN));
        User owner = newUser(Role.OWNER);
        long id = createRestaurant(admin, "연결 식당", "한식", owner.getId());

        mvc.perform(get("/restaurants/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("연결 식당"))
                .andExpect(jsonPath("$.openTime").value("11:00:00"));
    }

    @Test
    void onlyAdminCanRegisterAndOwnerMustBeAnOwner() throws Exception {
        User owner = newUser(Role.OWNER);
        User customer = newUser(Role.CUSTOMER);

        mvc.perform(post("/admin/restaurants").header("Authorization", token(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantJson("x", "한식", owner.getId())))
                .andExpect(status().isForbidden());

        String admin = token(newUser(Role.ADMIN));
        mvc.perform(post("/admin/restaurants").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantJson("x", "한식", customer.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_AN_OWNER"));
        mvc.perform(post("/admin/restaurants").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantJson("x", "한식", 999999)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("OWNER_NOT_FOUND"));
    }

    @Test
    void searchFiltersByNameAndCategoryWithoutLogin() throws Exception {
        String admin = token(newUser(Role.ADMIN));
        User owner = newUser(Role.OWNER);
        String unique = "검색" + UUID.randomUUID().toString().substring(0, 8);
        createRestaurant(admin, unique + " 국밥", "한식", owner.getId());
        createRestaurant(admin, unique + " 스시", "일식", owner.getId());

        mvc.perform(get("/restaurants").param("name", unique))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/restaurants").param("name", unique.toUpperCase()).param("category", "일식"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].category").value("일식"));
        mvc.perform(get("/restaurants/999999")).andExpect(status().isNotFound());
    }

    @Test
    void ownerOpensSlotsAndCustomerSeesRemainingSeats() throws Exception {
        String admin = token(newUser(Role.ADMIN));
        User owner = newUser(Role.OWNER);
        long id = createRestaurant(admin, "슬롯 식당", "양식", owner.getId());
        String ownerToken = token(owner);
        LocalDate date = LocalDate.now().plusDays(1);

        mvc.perform(post("/owner/restaurants/%d/slots".formatted(id)).header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(slotJson(date, "18:00", 4)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.capacity").value(4))
                .andExpect(jsonPath("$.remaining").value(4));
        mvc.perform(post("/owner/restaurants/%d/slots".formatted(id)).header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(slotJson(date, "19:00", 2)))
                .andExpect(status().isCreated());

        mvc.perform(get("/restaurants/%d/slots".formatted(id)).param("date", date.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].startTime").value("18:00:00"))
                .andExpect(jsonPath("$[1].remaining").value(2));
        mvc.perform(get("/restaurants/%d/slots".formatted(id)).param("date", date.plusDays(1).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/restaurants/%d/slots".formatted(id)).param("date", "not-a-date"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/restaurants/%d/slots".formatted(id))).andExpect(status().isBadRequest());
    }

    @Test
    void slotRulesAreEnforced() throws Exception {
        String admin = token(newUser(Role.ADMIN));
        User owner = newUser(Role.OWNER);
        long id = createRestaurant(admin, "규칙 식당", "한식", owner.getId());
        String ownerToken = token(owner);
        String path = "/owner/restaurants/%d/slots".formatted(id);
        LocalDate date = LocalDate.now().plusDays(2);

        // 중복
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                .content(slotJson(date, "12:00", 3))).andExpect(status().isCreated());
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(date, "12:00", 3)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLOT_EXISTS"));

        // 영업시간 밖 · 정각이 아님 · 마감 시각을 넘김 (20:00 시작은 21:00 에 끝나므로 허용, 21:00 시작은 불가)
        for (String time : new String[] {"10:00", "12:30", "21:00", "23:00"}) {
            mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                            .content(slotJson(date, time, 3)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SLOT_TIME"));
        }
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                .content(slotJson(date, "20:00", 3))).andExpect(status().isCreated());

        // 날짜 범위 · 좌석 수
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(LocalDate.now().minusDays(1), "12:00", 3)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("DATE_OUT_OF_RANGE"));
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(LocalDate.now().plusDays(15), "12:00", 3)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("DATE_OUT_OF_RANGE"));
        mvc.perform(post(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(date, "13:00", 0)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void ownerCannotOpenSlotsForAnotherOwnersRestaurant() throws Exception {
        String admin = token(newUser(Role.ADMIN));
        User owner = newUser(Role.OWNER);
        long id = createRestaurant(admin, "남의 식당", "한식", owner.getId());
        String otherOwner = token(newUser(Role.OWNER));

        mvc.perform(post("/owner/restaurants/%d/slots".formatted(id)).header("Authorization", otherOwner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(LocalDate.now().plusDays(1), "12:00", 3)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOUR_RESTAURANT"));
        mvc.perform(post("/owner/restaurants/%d/slots".formatted(id)).header("Authorization", token(newUser(Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(slotJson(LocalDate.now().plusDays(1), "12:00", 3)))
                .andExpect(status().isForbidden());
    }
}
