package com.example.omwomeok.system;

import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** FR-12 : 응답에 버전과 처리 환경(onprem / eks)을 표시함. 전환 시연 때 어느 쪽이 받았는지 확인하는 용도. */
// CI/CD 시연용 주석(12/22)
@RestController
class VersionController {

    private final String version;
    private final String servedEnv;

    VersionController(ObjectProvider<BuildProperties> buildProperties,
            @Value("${app.served-env:unknown}") String servedEnv) {
        BuildProperties build = buildProperties.getIfAvailable();
        this.version = build != null ? build.getVersion() : "dev";
        this.servedEnv = servedEnv;
    }

    @GetMapping("/version")
    Map<String, String> version() {
        return Map.of("version", version, "servedEnv", servedEnv);
    }
}
