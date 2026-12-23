package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OwnerReservationTest extends ReservationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    private static String statusBody(String status) {
        return "{\"status\":\"%s\"}".formatted(status);
    }

    private void startedYesterday(Slot slot) {
        jdbc.update("update slot set slot_date = ? where id = ?", LocalDate.now().minusDays(1), slot.getId());
    }

    @Test
    void ownerSeesOnlyOwnRestaurantsReservationsOfTheDay() throws Exception {
        User ownerA = newUser(Role.OWNER);
        User ownerB = newUser(Role.OWNER);
        Slot slotA = newSlot(ownerA, 3);
        Slot slotB = newSlot(ownerB, 3);
        User customer = newUser(Role.CUSTOMER);
        String customerToken = token(customer);
        long reservationA = reserve(customerToken, slotA.getId());
        reserve(token(newUser(Role.CUSTOMER)), slotB.getId());
        String date = slotA.getSlotDate().toString();

        mvc.perform(get("/owner/reservations").param("date", date).header("Authorization", token(ownerA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(reservationA))
                .andExpect(jsonPath("$[0].restaurantId").value(slotA.getRestaurantId()))
                .andExpect(jsonPath("$[0].startTime").value("18:00:00"))
                .andExpect(jsonPath("$[0].customerName").value("CUSTOMER"))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                // 고객의 이메일 · 비밀번호는 내려보내지 않음
                .andExpect(jsonPath("$[0].email").doesNotExist())
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());

        // 취소된 예약도 상태와 함께 보임
        mvc.perform(delete("/reservations/" + reservationA).header("Authorization", customerToken))
                .andExpect(status().isOk());
        mvc.perform(get("/owner/reservations").param("date", date).header("Authorization", token(ownerA)))
                .andExpect(jsonPath("$[0].status").value("CANCELED"));

        // 다른 날짜는 비어 있음
        mvc.perform(get("/owner/reservations").param("date", LocalDate.now().plusDays(5).toString())
                        .header("Authorization", token(ownerA)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void listNeedsDateAndOwnerRole() throws Exception {
        String owner = token(newUser(Role.OWNER));
        mvc.perform(get("/owner/reservations").header("Authorization", owner)).andExpect(status().isBadRequest());
        mvc.perform(get("/owner/reservations").param("date", "not-a-date").header("Authorization", owner))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/owner/reservations").param("date", LocalDate.now().toString())
                        .header("Authorization", token(newUser(Role.CUSTOMER))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/owner/reservations").param("date", LocalDate.now().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerMarksVisitedOrNoShowAfterTheTimeStarted() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 2);
        String customer = token(newUser(Role.CUSTOMER));
        long id = reserve(customer, slot.getId());
        String ownerToken = token(owner);
        String path = "/owner/reservations/%d/status".formatted(id);

        // 예약 시간이 되기 전에는 처리할 수 없음
        mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("VISITED")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_EARLY"));

        startedYesterday(slot);
        mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("VISITED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("VISITED"));
        // 같은 값을 다시 보내도 결과는 같음
        mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("VISITED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("VISITED"));
        // 잘못 눌렀을 때 노쇼로 바로잡을 수 있음
        mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("NO_SHOW")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_SHOW"));
        // 쓴 자리는 돌려주지 않고, 고객은 이제 취소할 수 없음
        assertThat(reserved(slot.getId())).isEqualTo(1);
        mvc.perform(delete("/reservations/" + id).header("Authorization", customer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_CANCELABLE"));
    }

    @Test
    void statusRulesAndOwnership() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 3);
        String customer = token(newUser(Role.CUSTOMER));
        long id = reserve(customer, slot.getId());
        startedYesterday(slot);
        String ownerToken = token(owner);
        String path = "/owner/reservations/%d/status".formatted(id);

        // 방문 · 노쇼 외의 값은 거절
        for (String bad : new String[] {"CONFIRMED", "CANCELED"}) {
            mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                            .content(statusBody(bad)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STATUS"));
        }
        mvc.perform(patch(path).header("Authorization", ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("SOMETHING")))
                .andExpect(status().isBadRequest());

        // 다른 사장 · 고객은 처리할 수 없음 (남의 예약은 없는 것처럼 404)
        mvc.perform(patch(path).header("Authorization", token(newUser(Role.OWNER)))
                        .contentType(MediaType.APPLICATION_JSON).content(statusBody("VISITED")))
                .andExpect(status().isNotFound());
        mvc.perform(patch(path).header("Authorization", customer).contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("VISITED")))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/owner/reservations/999999/status").header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(statusBody("VISITED")))
                .andExpect(status().isNotFound());

        // 취소된 예약은 바꿀 수 없음
        Slot future = newSlot(owner, 3);
        long canceled = reserve(customer, future.getId());
        mvc.perform(delete("/reservations/" + canceled).header("Authorization", customer)).andExpect(status().isOk());
        jdbc.update("update slot set slot_date = ? where id = ?", LocalDate.now().minusDays(1), future.getId());
        mvc.perform(patch("/owner/reservations/%d/status".formatted(canceled)).header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(statusBody("VISITED")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_UPDATABLE"));
    }
}
