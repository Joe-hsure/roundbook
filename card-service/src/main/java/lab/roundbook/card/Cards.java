package lab.roundbook.card;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/cards")
class Cards {
    record Draft(String instruction) {}
    record Card(UUID id, String instruction) {}

    private final JdbcClient jdbc;

    Cards(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Card create(@RequestBody Draft draft) {
        String value = draft.instruction() == null ? "" : draft.instruction().strip();
        if (value.isBlank() || value.length() > 240) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "instruction must contain 1 to 240 characters");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO inspection_card (id, instruction) VALUES (?, ?)")
                .params(id.toString(), value).update();
        return new Card(id, value);
    }

    @GetMapping("/{id}")
    Card read(@PathVariable UUID id) {
        String value = jdbc.sql("SELECT instruction FROM inspection_card WHERE id = ?")
                .param(id.toString()).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Card(id, value);
    }
}
