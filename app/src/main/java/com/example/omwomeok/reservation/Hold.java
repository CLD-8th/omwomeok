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

/**
 * 자리를 임시로 잡은 기록 (FR-03 · ADR-010).
 * 멱등성 키의 유니크 제약이 같은 요청의 두 번째 처리를 막음.
 */
@Entity
@Table(name = "hold",
        uniqueConstraints = @UniqueConstraint(name = "uk_hold_idempotency_key", columnNames = "idempotencyKey"),
        indexes = @Index(name = "idx_hold_status_expires", columnList = "status, expiresAt"))
public class Hold {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String idempotencyKey;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long slotId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HoldStatus status;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    protected Hold() {
    }

    public Hold(String idempotencyKey, Long userId, Long slotId, LocalDateTime now, LocalDateTime expiresAt) {
        this.idempotencyKey = idempotencyKey;
        this.userId = userId;
        this.slotId = slotId;
        this.status = HoldStatus.HELD;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    public void confirm() {
        this.status = HoldStatus.CONFIRMED;
    }

    public Long getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getSlotId() {
        return slotId;
    }

    public HoldStatus getStatus() {
        return status;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }
}
