package com.forgecore.domain.quality;
import java.time.Instant;
public record QualityCheckInput(String checkCode, String status, boolean blocking, Instant waiverValidUntil, Instant waiverRevokedAt) {}
