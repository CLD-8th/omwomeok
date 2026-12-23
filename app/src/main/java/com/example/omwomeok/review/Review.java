package com.example.omwomeok.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;

/** 후기 (FR-16). 방문 완료(VISITED) 예약 한 건에 하나만 쓸 수 있음 (reservationId 유니크). */
@Entity
@Table(name = "review",
        uniqueConstraints = @UniqueConstraint(name = "uk_review_reservation", columnNames = "reservationId"),
        indexes = @Index(name = "idx_review_restaurant", columnList = "restaurantId"))
public class Review {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long reservationId;

    @Column(nullable = false)
    private Long restaurantId;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private int rating;

    @Column(nullable = false, length = 1000)
    private String content;

    /** 사진이 있으면 S3 위치 (ADR-004). 없으면 null. */
    @Column(length = 200)
    private String imageKey;

    @Column(length = 30)
    private String imageContentType;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    protected Review() {
    }

    public Review(Long reservationId, Long restaurantId, Long userId, int rating, String content, String imageKey,
            String imageContentType, LocalDateTime createdAt) {
        this.reservationId = reservationId;
        this.restaurantId = restaurantId;
        this.userId = userId;
        this.rating = rating;
        this.content = content;
        this.imageKey = imageKey;
        this.imageContentType = imageContentType;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getReservationId() {
        return reservationId;
    }

    public Long getRestaurantId() {
        return restaurantId;
    }

    public Long getUserId() {
        return userId;
    }

    public int getRating() {
        return rating;
    }

    public String getContent() {
        return content;
    }

    public String getImageKey() {
        return imageKey;
    }

    public String getImageContentType() {
        return imageContentType;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
