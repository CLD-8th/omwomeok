package com.example.omwomeok.reservation;

import com.example.omwomeok.common.ApiException;
import com.example.omwomeok.reservation.ReservationDtos.HoldResponse;
import com.example.omwomeok.reservation.ReservationDtos.MyReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.OwnerReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.ReservationResponse;
import com.example.omwomeok.restaurant.Slot;
import com.example.omwomeok.restaurant.SlotRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 중복 예약 방지 (ADR-010).
 * - 초과 예약 : 한 트랜잭션에서 조건부 UPDATE 로 자리를 차감하고 hold 를 INSERT
 * - 재시도 중복 : 멱등성 키 유니크 (hold) · hold_id 유니크 (reservation)
 * 트랜잭션은 짧게 유지하고 안에서 외부 호출을 하지 않음.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
    private static final int MAX_KEY_LENGTH = 64;
    private static final int EXPIRE_BATCH = 100;

    private final HoldRepository holds;
    private final ReservationRepository reservations;
    private final SlotRepository slots;
    private final TransactionTemplate tx;
    private final long holdTtlMinutes;

    public ReservationService(HoldRepository holds, ReservationRepository reservations, SlotRepository slots,
            TransactionTemplate tx, @Value("${app.hold-ttl-minutes:5}") long holdTtlMinutes) {
        this.holds = holds;
        this.reservations = reservations;
        this.slots = slots;
        this.tx = tx;
        this.holdTtlMinutes = holdTtlMinutes;
    }

    /** 처음 만든 결과인지 (201), 같은 키의 기존 결과를 돌려주는지 (200) 를 함께 돌려줌. */
    public record Result<T>(T body, boolean created) {
    }

    /** FR-03 : 자리를 임시로 잡음. */
    public Result<HoldResponse> hold(Long userId, String idempotencyKey, Long slotId) {
        String key = validKey(idempotencyKey);
        var existing = holds.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return replay(existing.get(), userId, slotId);
        }
        try {
            Hold created = tx.execute(status -> createHold(userId, key, slotId));
            return new Result<>(HoldResponse.of(created), true);
        } catch (DataIntegrityViolationException e) {
            // 같은 키가 동시에 들어옴 : 트랜잭션이 롤백되어 차감도 함께 취소됨 → 먼저 만들어진 결과를 돌려줌
            Hold winner = holds.findByIdempotencyKey(key).orElseThrow(() -> e);
            return replay(winner, userId, slotId);
        }
    }

    private Hold createHold(Long userId, String key, Long slotId) {
        Slot slot = slots.findById(slotId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SLOT_NOT_FOUND", "예약 시간을 찾을 수 없습니다."));
        LocalDateTime now = LocalDateTime.now();
        if (!LocalDateTime.of(slot.getSlotDate(), slot.getStartTime()).isAfter(now)) {
            throw new ApiException(HttpStatus.CONFLICT, "SLOT_PASSED", "이미 지난 시간은 예약할 수 없습니다.");
        }
        if (slots.reserveOne(slotId) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "SOLD_OUT", "남은 자리가 없습니다.");
        }
        return holds.saveAndFlush(new Hold(key, userId, slotId, now, now.plusMinutes(holdTtlMinutes)));
    }

    private Result<HoldResponse> replay(Hold hold, Long userId, Long slotId) {
        if (!hold.getUserId().equals(userId) || !hold.getSlotId().equals(slotId)) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "이미 다른 요청에 쓰인 멱등성 키입니다.");
        }
        return new Result<>(HoldResponse.of(hold), false);
    }

    /** FR-04 : 잡아 둔 자리를 예약으로 확정함. */
    public Result<ReservationResponse> confirm(Long userId, Long holdId) {
        return tx.execute(status -> {
            // hold 행을 잠가서 같은 hold 의 동시 확정과 만료 스케줄러를 순서대로 처리
            Hold hold = holds.findByIdForUpdate(holdId)
                    .filter(h -> h.getUserId().equals(userId))
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "HOLD_NOT_FOUND", "임시로 잡은 자리를 찾을 수 없습니다."));
            var existing = reservations.findByHoldId(holdId);
            if (existing.isPresent()) {
                return new Result<>(ReservationResponse.of(existing.get()), false);
            }
            LocalDateTime now = LocalDateTime.now();
            if (hold.getStatus() != HoldStatus.HELD || !hold.getExpiresAt().isAfter(now)) {
                throw new ApiException(HttpStatus.CONFLICT, "HOLD_EXPIRED", "임시로 잡은 시간이 지났습니다. 다시 잡아 주세요.");
            }
            hold.confirm();
            Reservation saved = reservations.saveAndFlush(new Reservation(holdId, userId, hold.getSlotId(), now));
            return new Result<>(ReservationResponse.of(saved), true);
        });
    }

    /** FR-05 : 예약을 취소하고 자리를 돌려줌. 이미 취소된 예약을 다시 취소해도 자리는 한 번만 돌아옴. */
    public ReservationResponse cancel(Long userId, Long reservationId) {
        return tx.execute(status -> {
            Reservation reservation = reservations.findByIdForUpdate(reservationId)
                    .filter(r -> r.getUserId().equals(userId))
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "예약을 찾을 수 없습니다."));
            if (reservation.getStatus() == ReservationStatus.CANCELED) {
                return ReservationResponse.of(reservation);
            }
            if (reservation.getStatus() != ReservationStatus.CONFIRMED) {
                throw new ApiException(HttpStatus.CONFLICT, "NOT_CANCELABLE", "이미 처리된 예약은 취소할 수 없습니다.");
            }
            LocalDateTime now = LocalDateTime.now();
            Slot slot = slots.findById(reservation.getSlotId()).orElseThrow();
            if (!LocalDateTime.of(slot.getSlotDate(), slot.getStartTime()).isAfter(now)) {
                throw new ApiException(HttpStatus.CONFLICT, "TOO_LATE", "예약 시간이 지나 취소할 수 없습니다.");
            }
            reservation.cancel(now);
            slots.releaseOne(reservation.getSlotId());
            return ReservationResponse.of(reservation);
        });
    }

    /** FR-06 */
    public List<MyReservationResponse> mine(Long userId) {
        return reservations.findMine(userId);
    }

    /** FR-07 : 사장이 내 식당들의 날짜별 예약을 봄. */
    public List<OwnerReservationResponse> ownerReservations(Long ownerId, LocalDate date) {
        return reservations.findForOwner(ownerId, date);
    }

    /**
     * FR-11 : 사장이 예약을 방문 완료 또는 노쇼로 바꿈.
     * 예약 시간이 시작된 뒤에만 가능하고, 취소된 예약은 바꿀 수 없음. 같은 값을 다시 보내도 결과는 같음.
     * 방문 · 노쇼는 자리를 이미 쓴 것이므로 슬롯의 reserved 는 그대로 둠.
     */
    public ReservationResponse updateStatus(Long ownerId, Long reservationId, ReservationStatus newStatus) {
        if (newStatus != ReservationStatus.VISITED && newStatus != ReservationStatus.NO_SHOW) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "방문(VISITED) 또는 노쇼(NO_SHOW)만 지정할 수 있습니다.");
        }
        return tx.execute(status -> {
            Reservation reservation = reservations.findOwnedForUpdate(reservationId, ownerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "예약을 찾을 수 없습니다."));
            if (reservation.getStatus() == ReservationStatus.CANCELED) {
                throw new ApiException(HttpStatus.CONFLICT, "NOT_UPDATABLE", "취소된 예약은 바꿀 수 없습니다.");
            }
            if (reservation.getStatus() == newStatus) {
                return ReservationResponse.of(reservation);
            }
            Slot slot = slots.findById(reservation.getSlotId()).orElseThrow();
            if (LocalDateTime.of(slot.getSlotDate(), slot.getStartTime()).isAfter(LocalDateTime.now())) {
                throw new ApiException(HttpStatus.CONFLICT, "TOO_EARLY", "예약 시간이 되기 전에는 처리할 수 없습니다.");
            }
            reservation.markAs(newStatus);
            return ReservationResponse.of(reservation);
        });
    }

    /**
     * 만료된 hold 를 지우고 자리를 되돌림 (스케줄러가 주기적으로 호출).
     * SKIP LOCKED 라서 여러 Pod 에서 동시에 돌아도 같은 hold 를 두 번 처리하지 않음.
     */
    public int expireHolds() {
        Integer count = tx.execute(status -> {
            List<Hold> expired = holds.lockExpired(LocalDateTime.now(), EXPIRE_BATCH);
            for (Hold hold : expired) {
                slots.releaseOne(hold.getSlotId());
                holds.delete(hold);
            }
            return expired.size();
        });
        int n = count == null ? 0 : count;
        if (n > 0) {
            log.info("만료된 임시 예약 {}건을 정리하고 자리를 되돌림", n);
        }
        return n;
    }

    private static String validKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key 헤더는 1~" + MAX_KEY_LENGTH + "자여야 합니다.");
        }
        return key.trim();
    }
}
