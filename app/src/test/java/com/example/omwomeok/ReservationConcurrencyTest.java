package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.user.Role;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

/** ADR-010 : 같은 슬롯에 요청이 한꺼번에 몰려도 자리 수를 넘지 않고, 같은 요청은 한 번만 처리됨. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReservationConcurrencyTest extends ReservationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    /** 모든 작업을 같은 순간에 시작시키고 결과를 모아 돌려줌. */
    private List<MvcResult> runTogether(List<Callable<MvcResult>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            ready.await();
            go.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<MvcResult> holdTask(String token, String key, Long slotId) {
        return () -> mvc.perform(post("/reservations/hold").header("Authorization", token)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(holdBody(slotId))).andReturn();
    }

    private static long count(List<MvcResult> results, int status) {
        return results.stream().filter(r -> r.getResponse().getStatus() == status).count();
    }

    @Test
    void manyCustomersFightingForFewSeatsNeverOversell() throws Exception {
        int seats = 5;
        int customers = 30;
        Slot slot = newSlot(seats);
        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < customers; i++) {
            tasks.add(holdTask(token(newUser(Role.CUSTOMER)), UUID.randomUUID().toString(), slot.getId()));
        }

        List<MvcResult> results = runTogether(tasks);

        assertThat(count(results, 201)).isEqualTo(seats);
        assertThat(count(results, 409)).isEqualTo(customers - seats);
        assertThat(reserved(slot.getId())).isEqualTo(seats);
        assertThat(jdbc.queryForObject("select count(*) from hold where slot_id = ?", Integer.class, slot.getId()))
                .isEqualTo(seats);
    }

    @Test
    void sameKeyRetriedAtOnceCreatesOneHold() throws Exception {
        Slot slot = newSlot(5);
        String customer = token(newUser(Role.CUSTOMER));
        String key = UUID.randomUUID().toString();
        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(holdTask(customer, key, slot.getId()));
        }

        List<MvcResult> results = runTogether(tasks);

        Set<Long> holdIds = new HashSet<>();
        for (MvcResult r : results) {
            assertThat(r.getResponse().getStatus()).isIn(200, 201);
            holdIds.add(idOf(r.getResponse().getContentAsString(), "$.holdId"));
        }
        assertThat(holdIds).hasSize(1);
        assertThat(count(results, 201)).isEqualTo(1);
        assertThat(reserved(slot.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from hold where slot_id = ?", Integer.class, slot.getId()))
                .isEqualTo(1);
    }

    @Test
    void confirmAndCancelRetriedAtOnceHappenOnce() throws Exception {
        Slot slot = newSlot(3);
        String customer = token(newUser(Role.CUSTOMER));
        long holdId = idOf(holdTask(customer, UUID.randomUUID().toString(), slot.getId()).call()
                .getResponse().getContentAsString(), "$.holdId");

        List<Callable<MvcResult>> confirms = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            confirms.add(() -> mvc.perform(post("/reservations").header("Authorization", customer)
                    .contentType(MediaType.APPLICATION_JSON).content(confirmBody(holdId))).andReturn());
        }
        List<MvcResult> confirmed = runTogether(confirms);
        Set<Long> reservationIds = new HashSet<>();
        for (MvcResult r : confirmed) {
            assertThat(r.getResponse().getStatus()).isIn(200, 201);
            reservationIds.add(idOf(r.getResponse().getContentAsString(), "$.id"));
        }
        assertThat(reservationIds).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from reservation where hold_id = ?", Integer.class, holdId))
                .isEqualTo(1);

        long reservationId = reservationIds.iterator().next();
        List<Callable<MvcResult>> cancels = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            cancels.add(() -> mvc.perform(delete("/reservations/" + reservationId)
                    .header("Authorization", customer)).andReturn());
        }
        List<MvcResult> canceled = runTogether(cancels);
        assertThat(count(canceled, 200)).isEqualTo(10);
        assertThat(reserved(slot.getId())).isZero();
    }
}
