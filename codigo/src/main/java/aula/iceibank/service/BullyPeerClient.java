package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.time.Duration;
import java.util.Map;

@Component
public class BullyPeerClient {
    private final BankProperties properties;
    private final RestClient client;

    public BullyPeerClient(BankProperties properties, @Value("${bank.bully.timeout-ms:1000}") long timeout) {
        this.properties = properties;
        if (timeout <= 0) throw new IllegalArgumentException("Bully timeout must be positive");
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(timeout));
        factory.setReadTimeout(Duration.ofMillis(timeout));
        client = RestClient.builder().requestFactory(factory).build();
    }

    public boolean send(int peer, String action, String idField, long[] vector) {
        try {
            client.post().uri(properties.agencyUrl(peer) + "/bully/" + action)
                    .header("X-Agency-Key", properties.getInternalApiKey())
                    .body(Map.of(idField, properties.getAgencyId(), "vetorEnvio", vector))
                    .retrieve().toBodilessEntity();
            return true;
        } catch (RestClientException error) {
            return false;
        }
    }

    public BullyService.Status status(int peer) {
        try {
            var status = client.get().uri(properties.agencyUrl(peer) + "/bully/lider")
                    .retrieve().body(BullyService.Status.class);
            return status != null && status.idAgencia() == peer ? status : null;
        } catch (RestClientException error) {
            return null;
        }
    }
}
