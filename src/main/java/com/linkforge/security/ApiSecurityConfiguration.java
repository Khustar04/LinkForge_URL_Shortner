package com.linkforge.security;

import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.linkforge.controller.AnalyticsController;
import com.linkforge.controller.RedirectController;
import com.linkforge.controller.UrlController;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class ApiSecurityConfiguration {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder jwtDecoder, ObjectMapper mapper,
            ObjectProvider<HandlerMapping> mappings, @Value("${app.docs.enabled:false}") boolean docs) throws Exception {
        var errors = new SecurityProblemHandler(mapper);
        var jwtAuthentication = new JwtAuthenticationConverter();
        jwtAuthentication.setJwtGrantedAuthoritiesConverter(jwt -> List.of());

        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .headers(headers -> headers.cacheControl(cache -> cache.disable())
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                new OrRequestMatcher(
                                        PathPatternRequestMatcher.withDefaults().matcher("/api/v1/auth/**"),
                                        PathPatternRequestMatcher.withDefaults().matcher(UrlController.URLS_PATH + "/**")),
                                new CacheControlHeadersWriter())))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .oauth2ResourceServer(resource -> resource.authenticationEntryPoint(errors).accessDeniedHandler(errors)
                        .jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(jwtAuthentication)))
                .authorizeHttpRequests(requests -> {
                    if (docs) {
                        requests.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs.yaml",
                                "/v3/api-docs/swagger-config", "/swagger-ui.html", "/swagger-ui/index.html",
                                "/swagger-ui/index.css", "/swagger-ui/swagger-ui.css", "/swagger-ui/swagger-ui-bundle.js",
                                "/swagger-ui/swagger-ui-standalone-preset.js", "/swagger-ui/swagger-initializer.js",
                                "/swagger-ui/favicon-16x16.png", "/swagger-ui/favicon-32x32.png").permitAll();
                    }
                    requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me", UrlController.URLS_PATH,
                                UrlController.OWNED_URL_PATH, AnalyticsController.ROOT, AnalyticsController.GROUP).authenticated()
                        .requestMatchers(HttpMethod.POST, UrlController.URLS_PATH).authenticated()
                        .requestMatchers(HttpMethod.DELETE, UrlController.OWNED_URL_PATH).authenticated()
                        .anyRequest().access(new MvcCompatibility(mappings));
                })
                .build();
    }

    private record MvcCompatibility(ObjectProvider<HandlerMapping> mappings)
            implements AuthorizationManager<RequestAuthorizationContext> {

        @Override
        public AuthorizationDecision authorize(Supplier<? extends Authentication> authentication,
                RequestAuthorizationContext context) {
            var request = new RouteLookupRequest(context.getRequest());
            ServletRequestPathUtils.parseAndCache(request);
            try {
                for (HandlerMapping mapping : mappings.orderedStream().toList()) {
                    var chain = mapping.getHandler(request);
                    if (chain != null) {
                        // The redirect owns only the route actually selected by MVC. A future literal path
                        // resembling a short code must still be denied if it selects another controller.
                        boolean redirect = HttpMethod.GET.matches(request.getMethod())
                                && chain.getHandler() instanceof HandlerMethod method
                                && method.getBeanType() == RedirectController.class;
                        return new AuthorizationDecision(redirect);
                    }
                }
                return new AuthorizationDecision(true); // MVC renders its regular 404.
            } catch (HttpRequestMethodNotSupportedException | HttpMediaTypeNotSupportedException
                    | HttpMediaTypeNotAcceptableException ignored) {
                return new AuthorizationDecision(true); // MVC renders the error, with its framework headers.
            } catch (Exception ignored) {
                return new AuthorizationDecision(false);
            }
        }
    }

    private static final class RouteLookupRequest extends HttpServletRequestWrapper {

        private final Map<String, Object> attributes = new HashMap<>();

        RouteLookupRequest(HttpServletRequest request) {
            super(request);
            request.getAttributeNames().asIterator()
                    .forEachRemaining(name -> attributes.put(name, request.getAttribute(name)));
        }

        @Override
        public Object getAttribute(String name) {
            return attributes.get(name);
        }

        @Override
        public Enumeration<String> getAttributeNames() {
            return Collections.enumeration(attributes.keySet());
        }

        @Override
        public void setAttribute(String name, Object value) {
            if (value == null) {
                attributes.remove(name);
            } else {
                attributes.put(name, value);
            }
        }

        @Override
        public void removeAttribute(String name) {
            attributes.remove(name);
        }
    }
}
