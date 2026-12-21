package com.forgecore.app.common;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class HealthController { @GetMapping("/health") public Map<String,Object> health() { return Map.of("status", "UP", "service", "forgecore-api"); } }
