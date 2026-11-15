package aula.iceibank.controller;

import aula.iceibank.config.BankProperties;
import aula.iceibank.repository.AccountRepository;
import aula.iceibank.repository.EventLogRepository;
import aula.iceibank.service.AgencyTransactions;
import aula.iceibank.service.EventLogService;
import aula.iceibank.service.VectorClockService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AccountSynchronizationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AgencyTransactions transactions;
    @Autowired AccountRepository accounts;
    @Autowired EventLogRepository eventRepository;
    @Autowired EventLogService logs;
    @Autowired BankProperties properties;
    @Autowired VectorClockService clock;

    @Test
    void reportsCurrentStateOnConflictAndOnlyAppliesAfterReview() throws Exception {
        String token = login();
        JsonNode snapshot = snapshot(token, 3);
        assertEquals(snapshot, snapshot(token, 3), "A balance read must not invalidate its own snapshot");
        JsonNode updated = json(mvc.perform(post("/api/accounts/3/deposits")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":4}"))
                .andExpect(status().isOk()));
        UUID id = UUID.randomUUID();
        var conflict = json(send(token, 3, id, "DEPOSITO", 6, snapshot.get("vetorAtual"))
                .andExpect(status().isConflict()));
        assertEquals(updated, conflict.get("contaAtual"));
        assertEquals(updated.get("vetorAtual"), conflict.get("vetorAtual"));
        assertEquals(updated, snapshot(token, 3), "Conflict must not mutate account or vector");

        var applied = json(send(token, 3, id, "DEPOSITO", 6, updated.get("vetorAtual"))
                .andExpect(status().isOk()));
        assertEquals(updated.get("balance").longValue() + 6, applied.get("balance").longValue());
        assertEquals(applied, json(send(token, 3, id, "DEPOSITO", 6, updated.get("vetorAtual"))
                .andExpect(status().isOk())), "Replay uses the same UUID despite the stale vector");
        send(token, 3, id, "DEPOSITO", 7, updated.get("vetorAtual")).andExpect(status().isConflict());
        assertEquals(applied, snapshot(token, 3));
    }

    @Test
    void competingRequestsWithSameOperationIdProduceOneWithdrawal() throws Exception {
        String token = login();
        JsonNode before = snapshot(token, 6);
        UUID id = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> {
                start.await();
                return json(send(token, 6, id, "SAQUE", 2, before.get("vetorAtual")).andExpect(status().isOk()));
            });
            var right = executor.submit(() -> {
                start.await();
                return json(send(token, 6, id, "SAQUE", 2, before.get("vetorAtual")).andExpect(status().isOk()));
            });
            start.countDown();
            assertEquals(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS));
        }
        assertEquals(before.get("balance").longValue() - 2, snapshot(token, 6).get("balance").longValue());
    }

    @Test
    void requiresAuthenticationAndValidVector() throws Exception {
        String token = login();
        UUID id = UUID.randomUUID();
        var vector = mapper.readTree("[0,-1,0]");
        send(null, 3, id, "DEPOSITO", 1, vector).andExpect(status().isUnauthorized());
        send(token, 3, id, "DEPOSITO", 1, vector).andExpect(status().isBadRequest());
        send(token, 3, id, "TRANSFERENCIA", 1, vector).andExpect(status().isBadRequest());
    }

    @Test
    void rollbackDoesNotExposeAnUncommittedBalanceVectorOrLogEntry() throws Exception {
        String token = login();
        JsonNode original = snapshot(token, 3);
        String eventType = "ROLLBACK_" + UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> transactions.execute(() -> {
            var account = accounts.findById(3L).orElseThrow();
            account.credit(BigDecimal.ONE);
            logs.register(eventType, clock.localEvent(), "Should never leave the transaction");
            accounts.flush();
            throw new IllegalStateException("Forced rollback after flush");
        }));
        assertEquals(original, snapshot(token, 3));
        assertFalse(eventRepository.findAll().stream().anyMatch(event -> eventType.equals(event.getType())));
        Path path = Path.of(properties.getEventDirectory(), "eventos-agencia-" + properties.getAgencyId() + ".jsonl");
        assertFalse(Files.exists(path) && Files.readString(path).contains(eventType));
        send(token, 3, UUID.randomUUID(), "DEPOSITO", 1, original.get("vetorAtual"))
                .andExpect(status().isOk());
    }

    private ResultActions send(String token, long account, UUID id, String type, int value, JsonNode vector)
            throws Exception {
        var request = post("/api/accounts/" + account + "/sincronizar")
                .contentType(MediaType.APPLICATION_JSON).content(mapper.createObjectNode()
                        .put("operacaoId", id.toString()).put("tipo", type).put("valor", value)
                        .set("vetorConhecido", vector).toString());
        if (token != null) request.header("Authorization", token);
        return mvc.perform(request);
    }

    private JsonNode snapshot(String token, long account) throws Exception {
        return json(mvc.perform(get("/api/accounts/" + account).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.vetorAtual.length()").value(3)));
    }

    private String login() throws Exception {
        return "Bearer " + json(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())).get("token").asText();
    }

    private JsonNode json(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }
}
