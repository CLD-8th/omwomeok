package com.example.omwomeok.reservation;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public final class ReservationDtos {

    private ReservationDtos() {
    }

    public record HoldRequest(@NotNull Long slotId) {
    }

    public record HoldResponse(Long holdId, Long slotId, LocalDateTime expiresAt, HoldStatus status) {

        static HoldResponse of(Hold h) {
            return new HoldResponse(h.getId(), h.getSlotId(), h.getExpiresAt(), h.getStatus());
        }
    }

    public record ConfirmRequest(@NotNull Long holdId) {
    }

    public record ReservationResponse(Long id, Long holdId, Long slotId, ReservationStatus status,
            LocalDateTime createdAt) {

        static ReservationResponse of(Reservation r) {
            return new ReservationResponse(r.getId(), r.getHoldId(), r.getSlotId(), r.getStatus(), r.getCreatedAt());
        }
    }

    public record MyReservationResponse(Long id, ReservationStatus status, Long restaurantId, String restaurantName,
            LocalDate date, LocalTime startTime, LocalDateTime createdAt) {
    }

    /** FR-07 : 사장이 보는 예약 한 건. 고객은 이름만 보여 줌. */
    public record OwnerReservationResponse(Long id, Long restaurantId, String restaurantName, LocalDate date,
            LocalTime startTime, String customerName, ReservationStatus status, LocalDateTime createdAt) {
    }

    /** FR-11 : 방문 완료(VISITED) 또는 노쇼(NO_SHOW)만 보낼 수 있음. */
    public record StatusUpdateRequest(@NotNull ReservationStatus status) {
    }
}
