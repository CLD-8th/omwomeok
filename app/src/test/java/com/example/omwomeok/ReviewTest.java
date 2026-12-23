package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.storage.InMemoryImageStorage;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/** FR-16 후기. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReviewTest extends ReservationTestSupport {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    InMemoryImageStorage storage;

    @AfterEach
    void storageBack() {
        storage.setFailing(false);
    }

    /** 고객이 예약하고, 시간이 지난 뒤 사장이 방문 완료로 처리한 상태를 만듦. */
    private record Visit(Slot slot, String customerToken, long reservationId) {
    }

    private Visit visited(String status) throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 3);
        String customerToken = token(newUser(Role.CUSTOMER));
        long id = reserve(customerToken, slot.getId());
        jdbc.update("update slot set slot_date = ? where id = ?", LocalDate.now().minusDays(1), slot.getId());
        if (status != null) {
            mvc.perform(patch("/owner/reservations/" + id + "/status").header("Authorization", token(owner))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"%s\"}".formatted(status)))
                    .andExpect(status().isOk());
        }
        return new Visit(slot, customerToken, id);
    }

    private static MockMultipartHttpServletRequestBuilder review(long reservationId, int rating, String text) {
        MockMultipartHttpServletRequestBuilder b = multipart("/reviews");
        b.param("reservationId", String.valueOf(reservationId)).param("rating", String.valueOf(rating))
                .param("content", text);
        return b;
    }

    private static MockMultipartFile image() {
        return new MockMultipartFile("image", "r.png", "image/png", RestaurantImageTest.PNG);
    }

    @Test
    void visitedCustomerWritesReviewWithPhotoAndAnyoneReadsIt() throws Exception {
        Visit v = visited("VISITED");
        String body = mvc.perform(review(v.reservationId(), 5, "  맛있어요  ").file(image())
                        .header("Authorization", v.customerToken()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.restaurantId").value(v.slot().getRestaurantId()))
                .andExpect(jsonPath("$.rating").value(5))
                .andExpect(jsonPath("$.content").value("맛있어요"))
                .andExpect(jsonPath("$.authorName").value("CUSTOMER"))
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(body, "$.imageUrl");

        mvc.perform(get("/restaurants/" + v.slot().getRestaurantId() + "/reviews"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].imageUrl").value(url))
                .andExpect(jsonPath("$[0].email").doesNotExist());
        mvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().bytes(RestaurantImageTest.PNG));
    }

    @Test
    void photoIsOptional() throws Exception {
        Visit v = visited("VISITED");
        mvc.perform(review(v.reservationId(), 3, "보통").header("Authorization", v.customerToken()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.imageUrl").doesNotExist());
    }

    @Test
    void onlyOneReviewPerReservation() throws Exception {
        Visit v = visited("VISITED");
        mvc.perform(review(v.reservationId(), 4, "첫 후기").header("Authorization", v.customerToken()))
                .andExpect(status().isCreated());
        int before = storage.size();
        mvc.perform(review(v.reservationId(), 1, "두 번째").file(image()).header("Authorization", v.customerToken()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVIEW_EXISTS"));
        // 거절된 후기의 사진은 올라가지 않음
        assertThat(storage.size()).isEqualTo(before);
    }

    @Test
    void onlyVisitedReservationsOfMine() throws Exception {
        Visit noShow = visited("NO_SHOW");
        mvc.perform(review(noShow.reservationId(), 1, "안 갔지만").header("Authorization", noShow.customerToken()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_VISITED"));

        Visit confirmed = visited(null);
        mvc.perform(review(confirmed.reservationId(), 5, "아직").header("Authorization", confirmed.customerToken()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_VISITED"));

        Visit v = visited("VISITED");
        // 남의 예약은 없는 것처럼 404
        mvc.perform(review(v.reservationId(), 5, "남의 것").header("Authorization", token(newUser(Role.CUSTOMER))))
                .andExpect(status().isNotFound());
        // 사장 · 로그인 안 한 사용자는 쓸 수 없음
        mvc.perform(review(v.reservationId(), 5, "사장").header("Authorization", token(newUser(Role.OWNER))))
                .andExpect(status().isForbidden());
        mvc.perform(review(v.reservationId(), 5, "익명")).andExpect(status().isUnauthorized());
    }

    @Test
    void validatesRatingAndContent() throws Exception {
        Visit v = visited("VISITED");
        mvc.perform(review(v.reservationId(), 6, "별 6개").header("Authorization", v.customerToken()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_RATING"));
        mvc.perform(review(v.reservationId(), 0, "별 0개").header("Authorization", v.customerToken()))
                .andExpect(status().isBadRequest());
        mvc.perform(review(v.reservationId(), 3, "   ").header("Authorization", v.customerToken()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CONTENT"));
        mvc.perform(review(v.reservationId(), 3, "x".repeat(1001)).header("Authorization", v.customerToken()))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/reviews").param("rating", "3").param("content", "번호 없음")
                        .header("Authorization", v.customerToken()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void storageDownRejectsPhotoButNotTheWholeFeature() throws Exception {
        Visit v = visited("VISITED");
        storage.setFailing(true);
        mvc.perform(review(v.reservationId(), 5, "사진 포함").file(image()).header("Authorization", v.customerToken()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STORAGE_UNAVAILABLE"));
        // 사진 없이는 쓸 수 있음
        mvc.perform(review(v.reservationId(), 5, "사진 없이").header("Authorization", v.customerToken()))
                .andExpect(status().isCreated());
    }

    @Test
    void reviewsOfUnknownRestaurantIs404() throws Exception {
        mvc.perform(get("/restaurants/999999/reviews")).andExpect(status().isNotFound());
    }
}
