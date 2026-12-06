package aula.iceibank.controller;

import aula.iceibank.config.BankProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
public class HealthController {
    private final JdbcTemplate database;
    private final BankProperties properties;
    public HealthController(JdbcTemplate database, BankProperties properties) {
        this.database = database;
        this.properties = properties;
    }
    @GetMapping("/saude")
    public Map<String, Object> health() {
        database.queryForObject("SELECT 1", Integer.class);
        return Map.of("status", "UP", "agencia", properties.getAgencyId());
    }
}
