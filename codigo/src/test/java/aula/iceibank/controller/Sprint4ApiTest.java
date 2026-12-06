package aula.iceibank.controller;

import aula.iceibank.service.BullyService;
import aula.iceibank.twopc.TwoPhaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:sprint4-api;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class Sprint4ApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean BullyService bully;
    @MockitoBean TwoPhaseService protocol;
    private String token() throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("token").asText();
    }
    @Test void healthIsPublicAndProtocolRequiresInternalKeyBeforeBody() throws Exception {
        mvc.perform(get("/saude")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(post("/2pc/preparar").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/2pc/transacoes").header("x-token-interno", "ICEIBankInternalAgencyTestKey"))
                .andExpect(status().isOk());
        mvc.perform(post("/bully/coordenador").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/bully/coordenador").header("x-token-interno", "ICEIBankInternalAgencyTestKey")
                .contentType("application/json").content("{\"liderId\":2,\"vetorEnvio\":[0,0,1]}"))
                .andExpect(status().isOk());
    }
    @Test void transferPreservesJwtAndMapsDurableAbort() throws Exception {
        mvc.perform(post("/api/transfers").contentType("application/json")
                .content("{\"sourceAccount\":3,\"destinationAccount\":4,\"amount\":2}"))
                .andExpect(status().isUnauthorized());
        when(bully.status()).thenReturn(new BullyService.Status(0, 0));
        when(protocol.coordinate(any())).thenReturn(Map.of("resultado","ABORT","status","ABORTED","message","Saldo insuficiente"));
        mvc.perform(post("/api/transfers").header("Authorization","Bearer " + token()).contentType("application/json")
                .content("{\"sourceAccount\":3,\"destinationAccount\":4,\"amount\":2}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.resultado").value("ABORT"));
    }
    @Test void noLeaderDoesNotClaimNothingHappenedAndMalformedIs400() throws Exception {
        when(bully.status()).thenReturn(new BullyService.Status(0, null));
        mvc.perform(post("/api/transfers").header("Authorization","Bearer " + token()).contentType("application/json")
                .content("{\"sourceAccount\":3,\"destinationAccount\":4,\"amount\":2}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/2pc/preparar").header("x-token-interno","ICEIBankInternalAgencyTestKey")
                .contentType("application/json").content("{not json}")).andExpect(status().isBadRequest());
    }
}
