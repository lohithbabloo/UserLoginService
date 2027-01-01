package learning.project.userloginservice.config;

import java.util.Arrays;
import org.springframework.core.annotation.Order;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import learning.project.userloginservice.service.JwtAuthCustomFilter;
import learning.project.userloginservice.service.OauthFailureHandler;
import learning.project.userloginservice.service.OauthSuccessHandler;


@Configuration
@EnableWebSecurity
public class SecurityConfig {
   
    private OauthSuccessHandler successHandler;
    private OauthFailureHandler failureHandler;
    public SecurityConfig(OauthSuccessHandler successHandler,OauthFailureHandler failureHandler){
        this.successHandler = successHandler;
        this.failureHandler = failureHandler;
    }
    @Bean
    @Order(2)
    SecurityFilterChain interactive(HttpSecurity http, TrustedRedirects redirects,
            ObjectProvider<ProviderLogin> login) {
        http.securityMatcher("/oauth2/authorization/**", "/login/oauth2/code/**")
            .securityContext(c -> c.securityContextRepository(new RequestAttributeSecurityContextRepository()))
            .requestCache(c -> c.requestCache(new NullRequestCache()))
            .authorizeHttpRequests(a -> a.anyRequest().permitAll())
            .oauth2Login(oauth -> oauth
                .authorizationEndpoint(endpoint -> endpoint.authorizationRequestRepository(
                    new ReturnToAuthorizationRequestRepository(redirects)))
                .successHandler((request, response, auth) -> {
                    var token = (OAuth2AuthenticationToken) auth;
                    if ("github-sso".equals(token.getAuthorizedClientRegistrationId())) {
                        login.getObject().complete(request, response, token);
                    } else {
                        successHandler.onAuthenticationSuccess(request, response, token);
                    }
                }).failureHandler(failureHandler));
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthCustomFilter customFilter,
            TrustedRedirects redirects) {

        CsrfTokenRequestAttributeHandler handler = new CsrfTokenRequestAttributeHandler();
        handler.setCsrfRequestAttributeName(null);
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource(redirects)))
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()).csrfTokenRequestHandler(handler)
            )
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                .requestMatchers("/actuator/**").denyAll()
                .requestMatchers("/auth/**").permitAll()
                .requestMatchers(HttpMethod.OPTIONS).permitAll()
                .anyRequest().authenticated()
            ).exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, exception) ->
                    SecurityResponses.write(response, 401, "AUTHENTICATION_REQUIRED", false))
                .accessDeniedHandler((request, response, exception) -> SecurityResponses.write(response, 403,
                    exception instanceof CsrfException ? "CSRF_INVALID" : "ACCESS_DENIED", false)))
            // Keep sessions for OAuth state only, never as an alternative API credential.
            .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
            .requestCache(cache -> cache.requestCache(new NullRequestCache()))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .addFilterBefore(customFilter, CsrfFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(TrustedRedirects redirects) {
        CorsConfiguration cors = new CorsConfiguration();
        
        cors.setAllowedOrigins(Arrays.asList(
            "https://authify.duckdns.org","http://localhost:3000", redirects.origin(),"http://localhost:8080"
        ));
        cors.setAllowedMethods(Arrays.asList("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(Arrays.asList("Authorization", "Cache-Control", "Content-Type", "X-XSRF-TOKEN", CorrelationIdFilter.HEADER_NAME));
        cors.setExposedHeaders(Arrays.asList(CorrelationIdFilter.HEADER_NAME, "X-Auth-Error"));
        cors.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("No default users - use /auth/login");
        };
    }

    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    
}


