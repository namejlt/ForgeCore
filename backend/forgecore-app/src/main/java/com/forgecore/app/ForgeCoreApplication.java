package com.forgecore.app;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class ForgeCoreApplication { public static void main(String[] args) { SpringApplication.run(ForgeCoreApplication.class, args); } }
