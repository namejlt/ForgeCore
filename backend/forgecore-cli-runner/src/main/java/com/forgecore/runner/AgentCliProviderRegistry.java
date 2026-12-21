package com.forgecore.runner;
import java.util.*;
public final class AgentCliProviderRegistry {
  private final Map<String, AgentCliProvider> providers = new LinkedHashMap<>();
  public AgentCliProviderRegistry(Collection<AgentCliProvider> providers) { providers.forEach(p -> this.providers.put(p.kind(), p)); }
  public AgentCliProvider require(String kind) { AgentCliProvider p = providers.get(kind); if (p == null) throw new IllegalArgumentException("Unsupported Agent CLI provider: " + kind); return p; }
  public Set<String> registeredKinds() { return Collections.unmodifiableSet(providers.keySet()); }
}
