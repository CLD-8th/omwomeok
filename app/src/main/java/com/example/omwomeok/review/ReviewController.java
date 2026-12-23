package com.example.omwomeok.review;

import com.example.omwomeok.review.ReviewDtos.ReviewResponse;
import com.example.omwomeok.storage.ImageResponses;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class ReviewController {

    private final ReviewService service;

    ReviewController(ReviewService service) {
        this.service = service;
    }

    /**
     * FR-16 (고객) : multipart/form-data 로 reservationId · rating(1~5) · content 와 선택 사진(image)을 보냄.
     */
    @PostMapping(path = "/reviews", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ReviewResponse create(@AuthenticationPrincipal Jwt jwt, @RequestParam Long reservationId,
            @RequestParam int rating, @RequestParam String content,
            @RequestPart(name = "image", required = false) MultipartFile image) {
        return service.create(Long.valueOf(jwt.getSubject()), reservationId, rating, content, image);
    }

    /** FR-16 : 식당 후기 목록 (최신순, 로그인 없이 볼 수 있음). */
    @GetMapping("/restaurants/{id}/reviews")
    List<ReviewResponse> list(@PathVariable Long id) {
        return service.forRestaurant(id);
    }

    @GetMapping("/restaurants/{id}/reviews/{reviewId}/image")
    ResponseEntity<byte[]> image(@PathVariable Long id, @PathVariable Long reviewId) {
        return ImageResponses.of(service.imageFile(id, reviewId));
    }
}
