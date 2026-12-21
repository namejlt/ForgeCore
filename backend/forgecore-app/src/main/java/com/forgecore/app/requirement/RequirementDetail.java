package com.forgecore.app.requirement;
import java.util.List;
public record RequirementDetail(RequirementView requirement, RequirementVersionView currentVersion, List<RequirementVersionView> versions) {}
