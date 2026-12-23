package com.example.omwomeok.reservation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;

/** 확정된 예약 (FR-04). hold_id 유니크로 같은 hold 를 두 번 확정할 수 없음 (ADR-010). */
@Entity
@Table(name = "reservation",
        uniqueConstraints = @UniqueConstraint(name = "uk_reservation_hold", columnNames = "holdId"),
        indexes = {
                @Index(name = "idx_reservation_user", columnList = "userId"),
                @Index(name = "idx_reservation_slot", columnList = "slotId")})
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long holdId;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long slotId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime canceledAt;

    protected Reservation() {
    }

    public Reservation(Long holdId, Long userId, Long slotId, LocalDateTime now) {
        this.holdId = holdId;
        this.userId = userId;
        this.slotId = slotId;
        this.status = ReservationStatus.CONFIRMED;
        this.createdAt = now;
    }

    public void cancel(LocalDateTime now) {
        this.status = ReservationStatus.CANCELED;
        this.canceledAt = now;
    }

    public void markAs(ReservationStatus newStatus) {
        this.status = newStatus;
    }

    public Long getId() {
        return id;
    }

    public Long getHoldId() {
        return holdId;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getSlotId() {
        return slotId;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
