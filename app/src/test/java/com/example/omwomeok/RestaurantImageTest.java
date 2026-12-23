package com.example.omwomeok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.storage.InMemoryImageStorage;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.User;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;

/** FR-15 식당 사진 등록 · FR-10 상세의 사진 목록. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RestaurantImageTest extends ReservationTestSupport {

    /** PNG 파일의 앞 8바이트 + 아무 내용 (형식은 앞부분으로만 판단함). */
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4};

    @Autowired
    InMemoryImageStorage storage;

    @AfterEach
    void storageBack() {
        storage.setFailing(false);
    }

    static MockMultipartFile png() {
        // 클라이언트가 보낸 Content-Type 은 믿지 않으므로 일부러 다르게 둠
        return new MockMultipartFile("file", "photo.png", "application/octet-stream", PNG);
    }

    private String path(Slot slot) {
        return "/owner/restaurants/" + slot.getRestaurantId() + "/images";
    }

    @Test
    void ownerUploadsAndAnyoneCanSeeIt() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 1);

        String body = mvc.perform(multipart(path(slot)).file(png()).header("Authorization", token(owner)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.restaurantId").value(slot.getRestaurantId()))
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(body, "$.url");

        // 상세(FR-10)에 사진이 보이고, 로그인 없이 파일을 받을 수 있음
        mvc.perform(get("/restaurants/" + slot.getRestaurantId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.images.length()").value(1))
                .andExpect(jsonPath("$.images[0].url").value(url));
        mvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(PNG));

        // 다른 식당 번호로는 같은 사진을 찾을 수 없음
        mvc.perform(get("/restaurants/999999/images/" + idOf(body, "$.id"))).andExpect(status().isNotFound());
    }

    @Test
    void onlyTheOwnerOfTheRestaurantCanUpload() throws Exception {
        Slot slot = newSlot(1);
        mvc.perform(multipart(path(slot)).file(png()).header("Authorization", token(newUser(Role.OWNER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOUR_RESTAURANT"));
        mvc.perform(multipart(path(slot)).file(png()).header("Authorization", token(newUser(Role.CUSTOMER))))
                .andExpect(status().isForbidden());
        mvc.perform(multipart(path(slot)).file(png())).andExpect(status().isUnauthorized());
        mvc.perform(multipart("/owner/restaurants/999999/images").file(png())
                        .header("Authorization", token(newUser(Role.OWNER))))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsNonImagesAndMissingFile() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 1);
        String ownerToken = token(owner);
        // 이름 · Content-Type 이 그림이어도 내용이 그림이 아니면 거절
        var fake = new MockMultipartFile("file", "evil.png", "image/png", "<script>".getBytes());
        mvc.perform(multipart(path(slot)).file(fake).header("Authorization", ownerToken))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_IMAGE"));
        mvc.perform(multipart(path(slot)).file(new MockMultipartFile("file", new byte[0]))
                        .header("Authorization", ownerToken))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("EMPTY_FILE"));
        mvc.perform(multipart(path(slot)).header("Authorization", ownerToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void storageDownMeansTryLaterAndNothingIsRecorded() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 1);
        storage.setFailing(true);
        // 저장소(S3) 오류 때 다시 시도하라고 안내하고 DB 에는 남기지 않음 (ADR-004)
        mvc.perform(multipart(path(slot)).file(png()).header("Authorization", token(owner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STORAGE_UNAVAILABLE"));
        mvc.perform(get("/restaurants/" + slot.getRestaurantId())).andExpect(jsonPath("$.images.length()").value(0));
    }

    @Test
    void atMostTenImagesPerRestaurant() throws Exception {
        User owner = newUser(Role.OWNER);
        Slot slot = newSlot(owner, 1);
        String ownerToken = token(owner);
        for (int i = 0; i < 10; i++) {
            mvc.perform(multipart(path(slot)).file(png()).header("Authorization", ownerToken))
                    .andExpect(status().isCreated());
        }
        int before = storage.size();
        mvc.perform(multipart(path(slot)).file(png()).header("Authorization", ownerToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IMAGE_LIMIT"));
        assertThat(storage.size()).isEqualTo(before);
    }
}
