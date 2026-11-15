package aula.iceibank.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BullyControllerTest {
    @Autowired MockMvc mvc;

    @Test void publicStatusAndAuthenticatedCoordinator() throws Exception {
        mvc.perform(get("/bully/lider")).andExpect(status().isOk())
                .andExpect(jsonPath("$.idAgencia").value(0));
        var request = post("/bully/coordenador").contentType("application/json")
                .content("{\"liderId\":2,\"vetorEnvio\":[0,0,1]}");
        mvc.perform(request).andExpect(status().isUnauthorized());
        mvc.perform(request.header("X-Agency-Key", "ICEIBankInternalAgencyTestKey"))
                .andExpect(status().isOk());
    }

    @Test void rejectsInvalidVector() throws Exception {
        mvc.perform(post("/bully/coordenador").header("X-Agency-Key", "ICEIBankInternalAgencyTestKey")
                .contentType("application/json").content("{\"liderId\":2,\"vetorEnvio\":[1]}"))
                .andExpect(status().isBadRequest());
    }
}
