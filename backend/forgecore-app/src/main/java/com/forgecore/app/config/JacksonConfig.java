package com.forgecore.app.config;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
@Configuration
public class JacksonConfig { @Bean @Primary public ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); } }
