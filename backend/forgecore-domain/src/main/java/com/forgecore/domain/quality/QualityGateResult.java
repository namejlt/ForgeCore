package com.forgecore.domain.quality;
import java.util.List;
public record QualityGateResult(Decision decision, int blockingFailures, int waivedFailures, List<String> evaluatedChecks) { public enum Decision { PASS, WARN, BLOCK } }
