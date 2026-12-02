package lab.roundbook.desk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class AccessConfig {
    @Bean
    PasswordEncoder encoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService users(PasswordEncoder encoder, @Value("${DESK_PASSWORD}") String password) {
        if (password.isBlank()) {
            throw new IllegalArgumentException("DESK_PASSWORD is empty");
        }
        var user = User.withUsername("operator").password(encoder.encode(password)).roles("OPERATOR").build();
        return new InMemoryUserDetailsManager(user);
    }

    @Bean
    SecurityFilterChain access(HttpSecurity http) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var unauthorized = new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED);
        return http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/login.html", "/assets/**", "/session/csrf",
                                "/actuator/health/liveness", "/actuator/health/readiness", "/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .defaultAuthenticationEntryPointFor(unauthorized, paths.matcher("/lookup/**"))
                        .defaultAuthenticationEntryPointFor(unauthorized, paths.matcher("/cards")))
                .formLogin(form -> form.loginPage("/login.html").loginProcessingUrl("/login")
                        .defaultSuccessUrl("/", true).failureUrl("/login.html?error").permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login.html").deleteCookies("JSESSIONID"))
                .build();
    }
}
