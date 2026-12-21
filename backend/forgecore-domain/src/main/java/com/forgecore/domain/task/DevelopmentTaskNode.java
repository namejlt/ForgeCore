package com.forgecore.domain.task;
import java.util.List;
import java.util.UUID;
public record DevelopmentTaskNode(String key, List<String> dependencies, UUID repositoryId) { public DevelopmentTaskNode { dependencies = dependencies == null ? List.of() : List.copyOf(dependencies); } }
