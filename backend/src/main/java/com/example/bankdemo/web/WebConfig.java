package com.example.bankdemo.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final AuthInterceptor auth;

    /**
     * Comma separated list of browser origins allowed to call the API from another host, for
     * example the static copy of the interface on GitHub Pages:
     *   CORS_ORIGINS=https://mahmoudabdelhafze2006-afk.github.io
     * Empty (the default) = same-origin only, which is all a backend-served UI needs.
     */
    @Value("${app.cors.allowed-origins:}")
    private String allowedOrigins;

    public WebConfig(AuthInterceptor auth) { this.auth = auth; }

    @Override
    public void addInterceptors(InterceptorRegistry r) { r.addInterceptor(auth).addPathPatterns("/api/**"); }

    /**
     * Cross-origin support. The session cookie (JSESSIONID) is what keeps the user logged in, so
     * credentials must be allowed explicitly and the origin must match exactly - a wildcard is
     * never used, and only the /api/** surface is exposed.
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = allowedOrigins == null ? new String[0]
                : java.util.Arrays.stream(allowedOrigins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        if (origins.length == 0) return;
        registry.addMapping("/api/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PATCH", "OPTIONS")
                .allowedHeaders("Content-Type", "Idempotency-Key")
                .allowCredentials(true)
                .maxAge(3600);
    }

    /** NFR-03: defence in depth against XSS (the UI also never uses innerHTML for data). */
    @Bean
    public OncePerRequestFilter securityHeaders() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest q, HttpServletResponse s, FilterChain c) throws java.io.IOException, javax.servlet.ServletException {
                s.setHeader("Content-Security-Policy", "default-src 'self'; style-src 'self'; script-src 'self'; frame-ancestors 'none'");
                s.setHeader("X-Content-Type-Options", "nosniff");
                s.setHeader("X-Frame-Options", "DENY");
                if (q.getRequestURI().startsWith("/api/")) s.setHeader("Cache-Control", "no-store");
                c.doFilter(q, s);
            }
        };
    }
}
