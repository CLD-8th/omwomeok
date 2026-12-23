package com.example.omwomeok.reservation;

import com.example.omwomeok.reservation.ReservationDtos.ConfirmRequest;
import com.example.omwomeok.reservation.ReservationDtos.HoldRequest;
import com.example.omwomeok.reservation.ReservationDtos.HoldResponse;
import com.example.omwomeok.reservation.ReservationDtos.MyReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.OwnerReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.ReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.StatusUpdateRequest;
import com.example.omwomeok.reservation.ReservationService.Result;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReservationController {

    private final ReservationService service;

    ReservationController(ReservationService service) {
        this.service = service;
    }

    /** FR-03 : 처음이면 201, 같은 Idempotency-Key 의 재시도면 200 과 기존 결과. */
    @PostMapping("/reservations/hold")
    ResponseEntity<HoldResponse> hold(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody HoldRequest request) {
        Result<HoldResponse> result = service.hold(userId(jwt), idempotencyKey, request.slotId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.body());
    }

    /** FR-04 */
    @PostMapping("/reservations")
    ResponseEntity<ReservationResponse> confirm(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ConfirmRequest request) {
        Result<ReservationResponse> result = service.confirm(userId(jwt), request.holdId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.body());
    }

    /** FR-05 */
    @DeleteMapping("/reservations/{id}")
    ReservationResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return service.cancel(userId(jwt), id);
    }

    /** FR-06 */
    @GetMapping("/me/reservations")
    List<MyReservationResponse> mine(@AuthenticationPrincipal Jwt jwt) {
        return service.mine(userId(jwt));
    }

    /** FR-07 (사장) */
    @GetMapping("/owner/reservations")
    List<OwnerReservationResponse> ownerReservations(@AuthenticationPrincipal Jwt jwt,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.ownerReservations(userId(jwt), date);
    }

    /** FR-11 (사장) */
    @PatchMapping("/owner/reservations/{id}/status")
    ReservationResponse updateStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
            @Valid @RequestBody StatusUpdateRequest request) {
        return service.updateStatus(userId(jwt), id, request.status());
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
