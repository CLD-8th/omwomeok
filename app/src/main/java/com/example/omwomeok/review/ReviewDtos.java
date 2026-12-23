package com.example.omwomeok.review;

import java.time.LocalDateTime;

public final class ReviewDtos {

    private ReviewDtos() {
    }

    /** imageUrl 은 사진이 없으면 null · GET 하면 사진 파일을 받음 (로그인 없이 볼 수 있음). */
    public record ReviewResponse(Long id, Long restaurantId, String authorName, Integer rating, String content,
            String imageUrl, LocalDateTime createdAt) {

        static ReviewResponse of(Review v, String authorName) {
            String url = v.getImageKey() == null ? null
                    : "/restaurants/%d/reviews/%d/image".formatted(v.getRestaurantId(), v.getId());
            return new ReviewResponse(v.getId(), v.getRestaurantId(), authorName, v.getRating(), v.getContent(), url,
                    v.getCreatedAt());
        }
    }
}
