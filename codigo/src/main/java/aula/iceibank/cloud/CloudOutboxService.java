package aula.iceibank.cloud;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CloudOutboxService {
    private final CloudOutboxRepository entries;
    private final ObjectMapper mapper;
    private final boolean enabled;
    public CloudOutboxService(CloudOutboxRepository entries, ObjectMapper mapper,
                             @Value("${bank.cloud.enabled:false}") boolean enabled) {
        this.entries = entries; this.mapper = mapper; this.enabled = enabled;
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(TransferReceipt event) {
        if (!enabled) return;
        if (event.txId() == null || !("COMMIT".equals(event.resultado()) || "ABORT".equals(event.resultado())))
            throw new IllegalArgumentException("Expected a durable COMMIT or ABORT decision");
        try {
            String payload = mapper.writeValueAsString(event);
            var previous = entries.findById(event.txId());
            if (previous.isPresent()) {
                if (!previous.get().getPayload().equals(payload))
                    throw new IllegalStateException("Conflicting cloud event for an existing decision");
                return;
            }
            entries.save(new CloudOutboxEntry(event.txId(), payload));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize coordinator decision", exception);
        }
    }
}
