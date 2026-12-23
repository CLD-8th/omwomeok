package com.example.omwomeok;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.Restaurant;
import com.example.omwomeok.restaurant.RestaurantRepository;
import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.restaurant.SlotRepository;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.example.omwomeok.user.UserRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/** 예약 테스트가 함께 쓰는 준비 코드 : 계정 · 식당 · 슬롯을 만들고 로그인 토큰을 받음. */
abstract class ReservationTestSupport {

    static final String PASSWORD = "password123";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected UserRepository users;
    @Autowired
    protected RestaurantRepository restaurants;
    @Autowired
    protected SlotRepository slots;
    @Autowired
    protected PasswordEncoder passwordEncoder;

    protected User newUser(Role role) {
        return users.save(new User("r-" + UUID.randomUUID() + "@example.com", passwordEncoder.encode(PASSWORD),
                role.name(), role));
    }

    protected String token(User user) throws Exception {
        String body = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(user.getEmail(), PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }

    /** 내일 18시, 자리 capacity 개짜리 슬롯 하나를 가진 식당을 만듦. */
    protected Slot newSlot(int capacity) {
        return newSlot(newUser(Role.OWNER), capacity);
    }

    /** 주어진 사장의 식당에 내일 18시 슬롯을 만듦. */
    protected Slot newSlot(User owner, int capacity) {
        Restaurant restaurant = restaurants.save(new Restaurant("예약 식당 " + UUID.randomUUID(), "한식", "서울시 가상구 1",
                null, LocalTime.of(11, 0), LocalTime.of(21, 0), owner.getId()));
        return slots.save(new Slot(restaurant.getId(), LocalDate.now().plusDays(1), LocalTime.of(18, 0), capacity));
    }

    /** 임시로 잡고 바로 확정해서 예약 번호를 돌려줌. */
    protected long reserve(String customerToken, Long slotId) throws Exception {
        String hold = mvc.perform(post("/reservations/hold").header("Authorization", customerToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(slotId)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String confirmed = mvc.perform(post("/reservations").header("Authorization", customerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmBody(idOf(hold, "$.holdId"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return idOf(confirmed, "$.id");
    }

    protected int reserved(Long slotId) {
        return slots.findById(slotId).orElseThrow().getReserved();
    }

    protected static String holdBody(Long slotId) {
        return "{\"slotId\":%d}".formatted(slotId);
    }

    protected static String confirmBody(Long holdId) {
        return "{\"holdId\":%d}".formatted(holdId);
    }

    protected static long idOf(String body, String path) {
        return ((Number) JsonPath.read(body, path)).longValue();
    }
}
