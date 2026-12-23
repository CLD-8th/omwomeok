package com.example.omwomeok.seed;

import com.example.omwomeok.restaurant.Restaurant;
import com.example.omwomeok.restaurant.RestaurantRepository;
import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.restaurant.SlotRepository;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.example.omwomeok.user.UserRepository;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시험용 데이터 (SEED_ENABLED=true 일 때만). 가짜 데이터만 사용함 (실제 개인정보 금지).
 * 사장 · 관리자 계정은 가입으로 만들 수 없으므로 여기서 미리 만듦 (FR-18 · FR-19).
 * 식당이 이미 있으면 아무것도 하지 않으므로 여러 번 실행해도 안전함.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class SeedData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedData.class);
    private static final int SEAT_PER_SLOT = 4;

    private final UserRepository users;
    private final RestaurantRepository restaurants;
    private final SlotRepository slots;
    private final PasswordEncoder passwordEncoder;
    private final String password;
    private final int windowDays;

    SeedData(UserRepository users, RestaurantRepository restaurants, SlotRepository slots,
            PasswordEncoder passwordEncoder, @Value("${app.seed.password:}") String password,
            @Value("${app.booking-window-days:14}") int windowDays) {
        this.users = users;
        this.restaurants = restaurants;
        this.slots = slots;
        this.passwordEncoder = passwordEncoder;
        this.password = password;
        this.windowDays = windowDays;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (password.length() < 8) {
            throw new IllegalStateException("SEED_ENABLED=true 이면 SEED_PASSWORD 가 8자 이상이어야 합니다.");
        }
        if (restaurants.count() > 0) {
            log.info("시험용 데이터를 건너뜀 (식당이 이미 있음)");
            return;
        }
        user("admin@example.com", "관리자", Role.ADMIN);
        User owner1 = user("owner1@example.com", "사장1", Role.OWNER);
        User owner2 = user("owner2@example.com", "사장2", Role.OWNER);
        user("customer@example.com", "고객", Role.CUSTOMER);

        List<Restaurant> created = new ArrayList<>();
        created.add(restaurants.save(new Restaurant("한옥 국밥집", "한식", "서울시 가상구 1번길 1", "시험용 식당",
                LocalTime.of(11, 0), LocalTime.of(21, 0), owner1.getId())));
        created.add(restaurants.save(new Restaurant("바다 스시", "일식", "서울시 가상구 2번길 2", "시험용 식당",
                LocalTime.of(11, 0), LocalTime.of(21, 0), owner1.getId())));
        created.add(restaurants.save(new Restaurant("골목 파스타", "양식", "서울시 가상구 3번길 3", "시험용 식당",
                LocalTime.of(11, 0), LocalTime.of(21, 0), owner2.getId())));

        LocalDate today = LocalDate.now();
        List<Slot> all = new ArrayList<>();
        for (Restaurant r : created) {
            for (int d = 0; d <= windowDays; d++) {
                for (LocalTime t = r.getOpenTime(); t.isBefore(r.getCloseTime()); t = t.plusHours(1)) {
                    all.add(new Slot(r.getId(), today.plusDays(d), t, SEAT_PER_SLOT));
                }
            }
        }
        slots.saveAll(all);
        log.info("시험용 데이터를 채움: 계정 4개 · 식당 {}곳 · 슬롯 {}칸", created.size(), all.size());
    }

    private User user(String email, String name, Role role) {
        return users.findByEmail(email)
                .orElseGet(() -> users.save(new User(email, passwordEncoder.encode(password), name, role)));
    }
}
