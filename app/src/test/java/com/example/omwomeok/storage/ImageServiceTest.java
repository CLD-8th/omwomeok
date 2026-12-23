package com.example.omwomeok.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.omwomeok.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ImageServiceTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0};

    @Test
    void uploadDisabledBlocksUpload() {
        // UPLOAD_ENABLED=false 면 읽기만 되고 올리기는 막음
        var service = new ImageService(new InMemoryImageStorage(), false, 5_242_880);
        assertThatThrownBy(() -> service.check(new MockMultipartFile("file", JPEG)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode()).isEqualTo("UPLOAD_DISABLED");
    }

    @Test
    void tooLarge() {
        var service = new ImageService(new InMemoryImageStorage(), true, 4);
        assertThatThrownBy(() -> service.check(new MockMultipartFile("file", JPEG)))
                .extracting(e -> ((ApiException) e).getCode()).isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void detectsTypeFromContentNotName() {
        assertThat(ImageService.detectType(JPEG)).isEqualTo("image/jpeg");
        assertThat(ImageService.detectType("RIFF\0\0\0\0WEBPVP8 ".getBytes())).isEqualTo("image/webp");
        assertThat(ImageService.detectType("GIF89a".getBytes())).isNull();
        assertThat(ImageService.detectType(new byte[0])).isNull();
    }

    @Test
    void storesUnderPrefixWithExtension() {
        var storage = new InMemoryImageStorage();
        var service = new ImageService(storage, true, 5_242_880);
        var uploaded = service.store("restaurants/7", service.check(new MockMultipartFile("file", JPEG)));
        assertThat(uploaded.key()).startsWith("restaurants/7/").endsWith(".jpg");
        assertThat(storage.get(uploaded.key()).contentType()).isEqualTo("image/jpeg");
    }
}
