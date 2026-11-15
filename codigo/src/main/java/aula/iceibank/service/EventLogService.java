package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import aula.iceibank.entity.EventLog;
import aula.iceibank.repository.EventLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

@Service
public class EventLogService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventLogService.class);
    private final EventLogRepository repository;
    private final BankProperties properties;
    private final ObjectMapper objectMapper;

    public EventLogService(EventLogRepository repository, BankProperties properties, ObjectMapper objectMapper) {
        this.repository = repository;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public EventLog register(String type, long[] timestamp, String details) {
        EventLog event = repository.save(new EventLog(properties.getAgencyId(), type, timestamp, details));
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    publish(event);
                }
            });
        } else {
            publish(event);
        }
        return event;
    }

    public List<EventLog> timeline() {
        return repository.findAllByOrderByLamportTimestampAscAgencyIdAscWallClockAsc();
    }

    private synchronized void publish(EventLog event) {
        LOGGER.info("[Vetor {}] {} {}", event.getTimestampVetorial(), event.getType(), event.getDetails());
        try {
            Path directory = Path.of(properties.getEventDirectory());
            Files.createDirectories(directory);
            Path file = directory.resolve("eventos-agencia-" + properties.getAgencyId() + ".jsonl");
            String line = objectMapper.writeValueAsString(event) + System.lineSeparator();
            Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException exception) {
            // The event is already committed in H2; a JSONL error must not invite a financial retry.
            LOGGER.warn("Could not export committed event {} to JSONL", event.getId(), exception);
        }
    }
}
