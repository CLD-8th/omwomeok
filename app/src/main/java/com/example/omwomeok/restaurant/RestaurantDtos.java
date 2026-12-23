package com.example.omwomeok.restaurant;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

public final class RestaurantDtos {

    private RestaurantDtos() {
    }

    /** FR-18 : 관리자가 식당을 등록하면서 사장 계정을 연결함. */
    public record CreateRestaurantRequest(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Size(max = 30) String category,
            @NotBlank @Size(max = 200) String address,
            @Size(max = 1000) String description,
            @NotNull LocalTime openTime,
            @NotNull LocalTime closeTime,
            @NotNull Long ownerId) {
    }

    /** FR-14 : 사장이 날짜 · 시간 · 좌석 수를 등록함. 시간은 정각 (예: 18:00) · 한 칸은 1시간. */
    public record CreateSlotRequest(
            @NotNull LocalDate date,
            @NotNull LocalTime startTime,
            @NotNull @Min(1) @Max(200) Integer capacity) {
    }

    public record RestaurantResponse(Long id, String name, String category, String address, String description,
            LocalTime openTime, LocalTime closeTime, Long ownerId) {

        static RestaurantResponse of(Restaurant r) {
            return new RestaurantResponse(r.getId(), r.getName(), r.getCategory(), r.getAddress(),
                    r.getDescription(), r.getOpenTime(), r.getCloseTime(), r.getOwnerId());
        }
    }

    /** FR-10 : 식당 상세. 목록(FR-01) 항목에 사진 목록을 더함. */
    public record RestaurantDetailResponse(Long id, String name, String category, String address, String description,
            LocalTime openTime, LocalTime closeTime, Long ownerId, List<ImageResponse> images) {

        static RestaurantDetailResponse of(Restaurant r, List<ImageResponse> images) {
            return new RestaurantDetailResponse(r.getId(), r.getName(), r.getCategory(), r.getAddress(),
                    r.getDescription(), r.getOpenTime(), r.getCloseTime(), r.getOwnerId(), images);
        }
    }

    /** FR-15 : url 로 GET 하면 사진 파일을 받음 (로그인 없이 볼 수 있음). */
    public record ImageResponse(Long id, Long restaurantId, String url, LocalDateTime createdAt) {

        static ImageResponse of(RestaurantImage image) {
            return new ImageResponse(image.getId(), image.getRestaurantId(),
                    "/restaurants/%d/images/%d".formatted(image.getRestaurantId(), image.getId()),
                    image.getCreatedAt());
        }
    }

    /** FR-17 : 무작위로 고른 식당과 그 날 남은 자리가 있는 시간들 · slots[].id 로 바로 자리 잡기(FR-03)를 할 수 있음. */
    public record RouletteResponse(RestaurantResponse restaurant, LocalDate date, List<SlotResponse> slots) {
    }

    /** remaining = 남은 자리 (capacity - reserved). */
    public record SlotResponse(Long id, Long restaurantId, LocalDate date, LocalTime startTime, int capacity,
            int remaining) {

        static SlotResponse of(Slot s) {
            return new SlotResponse(s.getId(), s.getRestaurantId(), s.getSlotDate(), s.getStartTime(),
                    s.getCapacity(), s.getRemaining());
        }
    }
}
