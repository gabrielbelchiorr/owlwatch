package dev.owlwatch.shared.web;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/platform")
public class PlatformController {
    @GetMapping
    public PlatformInfo info() {
        return new PlatformInfo("Owlwatch", "0.1.0", "OPERATIONS");
    }

    public record PlatformInfo(String name, String version, String stage) {}
}
