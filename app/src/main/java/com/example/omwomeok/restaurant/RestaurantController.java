package com.example.omwomeok.restaurant;

import com.example.omwomeok.restaurant.RestaurantDtos.CreateRestaurantRequest;
import com.example.omwomeok.restaurant.RestaurantDtos.CreateSlotRequest;
import com.example.omwomeok.restaurant.RestaurantDtos.ImageResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RestaurantDetailResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RestaurantResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RouletteResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.SlotResponse;
import jakarta.validation.Valid;
import com.example.omwomeok.storage.ImageResponses;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class RestaurantController {

    private final RestaurantService service;

    RestaurantController(RestaurantService service) {
        this.service = service;
    }

    /** FR-18 (관리자) */
    @PostMapping("/admin/restaurants")
    @ResponseStatus(HttpStatus.CREATED)
    RestaurantResponse create(@Valid @RequestBody CreateRestaurantRequest request) {
        return service.create(request);
    }

    /** FR-01 */
    @GetMapping("/restaurants")
    List<RestaurantResponse> search(@RequestParam(required = false) String name,
            @RequestParam(required = false) String category) {
        return service.search(name, category);
    }

    /** FR-10 */
    @GetMapping("/restaurants/{id}")
    RestaurantDetailResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    /** FR-02 */
    @GetMapping("/restaurants/{id}/slots")
    List<SlotResponse> slots(@PathVariable Long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.slotsOn(id, date);
    }

    /** FR-14 (사장) */
    @PostMapping("/owner/restaurants/{id}/slots")
    @ResponseStatus(HttpStatus.CREATED)
    SlotResponse openSlot(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
            @Valid @RequestBody CreateSlotRequest request) {
        return service.openSlot(Long.valueOf(jwt.getSubject()), id, request);
    }

    /** FR-15 (사장) : multipart/form-data 의 file 파트로 사진 한 장을 올림. */
    @PostMapping(path = "/owner/restaurants/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ImageResponse addImage(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
            @RequestPart("file") MultipartFile file) {
        return service.addImage(Long.valueOf(jwt.getSubject()), id, file);
    }

    /** FR-15 · FR-10 : 사진 파일. */
    @GetMapping("/restaurants/{id}/images/{imageId}")
    ResponseEntity<byte[]> image(@PathVariable Long id, @PathVariable Long imageId) {
        return ImageResponses.of(service.imageFile(id, imageId));
    }

    /** FR-17 : 오늘 뭐 먹지 룰렛 (로그인 없이 가능 · 자리 잡기는 로그인 필요). */
    @GetMapping("/roulette")
    RouletteResponse roulette(@RequestParam(required = false) String category,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.roulette(category, date);
    }
}
