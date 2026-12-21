package com.forgecore.app.knowledge;
import java.util.List;
public interface EmbeddingProvider { String modelCode(); List<String> embed(List<String> texts); }
