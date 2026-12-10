package learning.project.userloginservice.config;

import java.util.Arrays;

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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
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
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthCustomFilter customFilter,
            TrustedRedirects redirects) {

        CsrfTokenRequestAttributeHandler handler = new CsrfTokenRequestAttributeHandler();
        handler.setCsrfRequestAttributeName(null);
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource(redirects)))
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()).csrfTokenRequestHandler(handler)
            ).oauth2Login(oauth -> oauth
                .authorizationEndpoint(endpoint -> endpoint.authorizationRequestRepository(
                    new ReturnToAuthorizationRequestRepository(redirects)))
                .successHandler(successHandler).failureHandler(failureHandler))
            .authorizeHttpRequests(auth -> auth    
                .requestMatchers("/actuator/**").permitAll()
                .requestMatchers("/oauth2/**", "/login/**").permitAll()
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
        return new BCryptPasswordEncoder();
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


