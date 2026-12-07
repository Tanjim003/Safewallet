package com.wallet.safewallet.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Baseline endpoint for load tests: no DB, no auth, a tiny JSON body.
 * Measures the cost of the stack itself (Tomcat, filter chain, Spring MVC, Jackson),
 * and is the like-for-like target for comparing with a minimal Go service.
 * Only exists when the "bench" profile is active.
 */
@Profile("bench")
@RestController
@RequestMapping("/api/bench")
public class BenchController {

    private static final Map<String, String> PONG = Map.of("status", "ok");

    @GetMapping("/ping")
    public Map<String, String> ping() {
        return PONG;
    }
}
