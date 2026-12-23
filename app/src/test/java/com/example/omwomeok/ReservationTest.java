package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.reservation.ReservationService;
import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.user.Role;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReservationTest extends ReservationTestSupport {

    @Autowired
    ReservationService reservationService;
    @Autowired
    JdbcTemplate jdbc;

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private MvcResult hold(String token, String key, Long slotId) throws Exception {
        return mvc.perform(post("/reservations/hold").header("Authorization", token).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(holdBody(slotId))).andReturn();
    }

    private long holdOk(String token, Long slotId) throws Exception {
        MvcResult r = hold(token, key(), slotId);
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return idOf(r.getResponse().getContentAsString(), "$.holdId");
    }

    private long confirmOk(String token, long holdId) throws Exception {
        String body = mvc.perform(post("/reservations").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmBody(holdId)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return idOf(body, "$.id");
    }

    private void expire(long holdId) {
        jdbc.update("update hold set expires_at = ? where id = ?", LocalDateTime.now().minusMinutes(1), holdId);
    }

    @Test
    void holdConfirmCancelFlowMovesSeatsAndShowsInMyReservations() throws Exception {
        Slot slot = newSlot(2);
        String customer = token(newUser(Role.CUSTOMER));

        long holdId = holdOk(customer, slot.getId());
        assertThat(reserved(slot.getId())).isEqualTo(1);
        mvc.perform(get("/restaurants/%d/slots".formatted(slot.getRestaurantId()))
                        .param("date", slot.getSlotDate().toString()))
                .andExpect(jsonPath("$[0].remaining").value(1));

        long reservationId = confirmOk(customer, holdId);
        assertThat(reserved(slot.getId())).isEqualTo(1);
        mvc.perform(get("/me/reservations").header("Authorization", customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(reservationId))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].startTime").value("18:00:00"));

        mvc.perform(delete("/reservations/" + reservationId).header("Authorization", customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));
        assertThat(reserved(slot.getId())).isZero();

        // 같은 취소를 다시 보내도 자리는 한 번만 돌아옴
        mvc.perform(delete("/reservations/" + reservationId).header("Authorization", customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELED"));
        assertThat(reserved(slot.getId())).isZero();
    }

    @Test
    void sameIdempotencyKeyReturnsSameHoldAndDeductsOnce() throws Exception {
        Slot slot = newSlot(3);
        String customer = token(newUser(Role.CUSTOMER));
        String key = key();

        MvcResult first = hold(customer, key, slot.getId());
        MvcResult second = hold(customer, key, slot.getId());
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(idOf(second.getResponse().getContentAsString(), "$.holdId"))
                .isEqualTo(idOf(first.getResponse().getContentAsString(), "$.holdId"));
        assertThat(reserved(slot.getId())).isEqualTo(1);

        // 다른 사람이 같은 키를 쓰면 거절
        String other = token(newUser(Role.CUSTOMER));
        mvc.perform(post("/reservations/hold").header("Authorization", other).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(slot.getId())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(reserved(slot.getId())).isEqualTo(1);

        // 키가 없으면 400
        mvc.perform(post("/reservations/hold").header("Authorization", customer)
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(slot.getId())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void soldOutWhenNoSeatsLeftAndMissingSlotIs404() throws Exception {
        Slot slot = newSlot(1);
        String a = token(newUser(Role.CUSTOMER));
        String b = token(newUser(Role.CUSTOMER));
        holdOk(a, slot.getId());

        MvcResult r = hold(b, key(), slot.getId());
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(r.getResponse().getContentAsString()).contains("SOLD_OUT");
        assertThat(reserved(slot.getId())).isEqualTo(1);

        assertThat(hold(a, key(), 999999L).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void confirmIsIdempotentAndRejectsOthersAndExpiredHolds() throws Exception {
        Slot slot = newSlot(2);
        String customer = token(newUser(Role.CUSTOMER));
        long holdId = holdOk(customer, slot.getId());

        long reservationId = confirmOk(customer, holdId);
        // 같은 hold 를 다시 확정해도 같은 예약을 돌려주고 새로 만들지 않음
        mvc.perform(post("/reservations").header("Authorization", customer)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmBody(holdId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(reservationId));

        // 남의 hold 는 찾을 수 없음
        long othersHold = holdOk(token(newUser(Role.CUSTOMER)), slot.getId());
        mvc.perform(post("/reservations").header("Authorization", customer)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmBody(othersHold)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("HOLD_NOT_FOUND"));

        // 시간이 지난 hold 는 확정 불가
        Slot slot2 = newSlot(1);
        String late = token(newUser(Role.CUSTOMER));
        long lateHold = holdOk(late, slot2.getId());
        expire(lateHold);
        mvc.perform(post("/reservations").header("Authorization", late)
                        .contentType(MediaType.APPLICATION_JSON).content(confirmBody(lateHold)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_EXPIRED"));
    }

    @Test
    void expiryJobReturnsSeatsOfExpiredHoldsButKeepsConfirmedOnes() throws Exception {
        Slot slot = newSlot(2);
        String a = token(newUser(Role.CUSTOMER));
        String b = token(newUser(Role.CUSTOMER));
        long expiredHold = holdOk(a, slot.getId());
        long confirmedHold = holdOk(b, slot.getId());
        confirmOk(b, confirmedHold);
        assertThat(reserved(slot.getId())).isEqualTo(2);

        expire(expiredHold);
        expire(confirmedHold);   // 확정된 hold 는 시간이 지나도 정리 대상이 아님
        int cleaned = reservationService.expireHolds();

        assertThat(cleaned).isGreaterThanOrEqualTo(1);
        assertThat(reserved(slot.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from hold where id = ?", Integer.class, expiredHold)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reservation where hold_id = ?", Integer.class,
                confirmedHold)).isEqualTo(1);
        // 두 번 돌려도 같은 hold 를 두 번 처리하지 않음
        reservationService.expireHolds();
        assertThat(reserved(slot.getId())).isEqualTo(1);
        // 돌려받은 자리를 다른 사람이 잡을 수 있음
        holdOk(token(newUser(Role.CUSTOMER)), slot.getId());
    }

    @Test
    void cancelRulesAndPassedSlots() throws Exception {
        Slot slot = newSlot(2);
        String customer = token(newUser(Role.CUSTOMER));
        long reservationId = confirmOk(customer, holdOk(customer, slot.getId()));

        // 남의 예약은 찾을 수 없음
        mvc.perform(delete("/reservations/" + reservationId).header("Authorization", token(newUser(Role.CUSTOMER))))
                .andExpect(status().isNotFound());

        // 예약 시간이 지나면 취소 불가
        jdbc.update("update slot set slot_date = ? where id = ?", LocalDate.now().minusDays(1), slot.getId());
        mvc.perform(delete("/reservations/" + reservationId).header("Authorization", customer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_LATE"));

        // 지난 시간은 잡을 수 없음
        MvcResult r = hold(customer, key(), slot.getId());
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(r.getResponse().getContentAsString()).contains("SLOT_PASSED");
    }

    @Test
    void onlyCustomersCanReserve() throws Exception {
        Slot slot = newSlot(1);
        for (Role role : new Role[] {Role.OWNER, Role.ADMIN}) {
            mvc.perform(post("/reservations/hold").header("Authorization", token(newUser(role)))
                            .header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
                            .content(holdBody(slot.getId())))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/reservations/hold").header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(slot.getId())))
                .andExpect(status().isUnauthorized());
        assertThat(reserved(slot.getId())).isZero();
    }
}
