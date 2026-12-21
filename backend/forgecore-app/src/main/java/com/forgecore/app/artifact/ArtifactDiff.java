package com.forgecore.app.artifact;
import java.util.List;
public record ArtifactDiff(String fromId, String toId, boolean binary, List<String> added, List<String> removed) {}
