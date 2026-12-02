package lab.roundbook.desk;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionApi {
    record Token(String token, String headerName) {}

    @GetMapping("/session/csrf")
    Token csrf(CsrfToken csrf) {
        return new Token(csrf.getToken(), csrf.getHeaderName());
    }
}
