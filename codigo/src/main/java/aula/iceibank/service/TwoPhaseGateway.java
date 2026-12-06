package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import aula.iceibank.dto.TransferRequest;
import aula.iceibank.exception.BusinessException;
import aula.iceibank.twopc.TwoPhaseService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.time.Duration;
import java.util.Map;

@Service
public class TwoPhaseGateway {
    private final BullyService bully;
    private final TwoPhaseService protocol;
    private final BankProperties bank;
    private final RestClient client;
    public TwoPhaseGateway(BullyService bully, TwoPhaseService protocol, BankProperties bank,
                           @Value("${bank.twopc.gateway-timeout-ms:12000}") long timeout) {
        this.bully = bully; this.protocol = protocol; this.bank = bank;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofMillis(timeout));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    @SuppressWarnings("unchecked")
    public Map<String,Object> transfer(TransferRequest request) {
        Integer leader = bully.status().liderAtual();
        if (leader == null) throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "Sem líder eleito. Tente novamente mais tarde.");
        if (leader == bank.getAgencyId()) return protocol.coordinate(request);
        try {
            var response = client.post().uri(bank.agencyUrl(leader) + "/2pc/coordenar")
                    .header("x-token-interno", bank.getInternalApiKey()).body(request)
                    .retrieve().body(Map.class);
            if (response == null) throw new IllegalStateException("Empty coordinator response");
            return response;
        } catch (RestClientException | IllegalStateException unavailable) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Coordenador indisponível ou resposta perdida. O resultado pode estar em recuperação; consulte os saldos antes de repetir.");
        }
    }
}
