package com.forgecore.domain.task;
import java.util.List;
public record TaskDagReport(boolean valid, List<String> errors) {}
