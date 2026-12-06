package aula.iceibank.cloud;

import aula.iceibank.service.AgencyTransactions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import software.amazon.awssdk.services.sns.SnsClient;
import java.math.BigDecimal;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;

@SpringBootTest(properties = {"bank.cloud.enabled=true", "bank.cloud.topic-arn=arn:aws:sns:us-east-1:000000000000:test",
    "bank.cloud.endpoint=http://127.0.0.1:1", "bank.cloud.retry-interval-ms=3600000",
    "spring.datasource.url=jdbc:h2:mem:outbox-test;DB_CLOSE_DELAY=-1"})
class CloudOutboxTest {
    @MockitoBean SnsClient sns;
    @Autowired CloudOutboxService outbox;
    @Autowired CloudOutboxRepository entries;
    @Autowired AgencyTransactions transactions;
    @Autowired CloudOutboxDispatcher dispatcher;

    @Test void decisionAndOutboxCommitOrRollbackTogetherAndDuplicateDoesNotReplace() {
        UUID id = UUID.randomUUID();
        TransferReceipt event = new TransferReceipt(id, "ABORT", 3, 4, new BigDecimal("25.00"), 2,
                "2026-12-06T12:00:00Z");
        assertThrows(IllegalStateException.class, () -> transactions.execute(() -> {
            outbox.enqueue(event);
            throw new IllegalStateException("bank rollback");
        }));
        assertFalse(entries.existsById(id));
        transactions.execute(() -> { outbox.enqueue(event); return null; });
        assertTrue(entries.existsById(id));
        transactions.execute(() -> { outbox.enqueue(event); return null; });
        assertTrue(entries.findById(id).orElseThrow().getPayload().contains("ABORT"));
        CloudOutboxEntry entry = entries.findById(id).orElseThrow();
        assertNull(entry.getPublishedAt());
        entry.retry();
        assertEquals(1, entry.getAttempts());
        assertTrue(entry.getNextAttempt().isAfter(java.time.Instant.now()));
    }

    @Test void failedPublicationRemainsDurableAndConfirmedPublicationIsMarked() {
        UUID failedId = UUID.randomUUID();
        transactions.execute(() -> {
            outbox.enqueue(new TransferReceipt(failedId, "COMMIT", 3, 4, BigDecimal.TEN, 2, "2026-12-06T12:00:00Z"));
            return null;
        });
        doThrow(new IllegalStateException("SNS unavailable"))
                .when(sns).publish(any(java.util.function.Consumer.class));
        dispatcher.dispatch();
        CloudOutboxEntry retry = entries.findById(failedId).orElseThrow();
        assertNull(retry.getPublishedAt());
        assertEquals(1, retry.getAttempts());
        reset(sns);
        UUID deliveredId = UUID.randomUUID();
        transactions.execute(() -> {
            outbox.enqueue(new TransferReceipt(deliveredId, "ABORT", 3, 4, BigDecimal.TEN, 2, "2026-12-06T12:01:00Z"));
            return null;
        });
        dispatcher.dispatch();
        assertNotNull(entries.findById(deliveredId).orElseThrow().getPublishedAt());
        assertNull(entries.findById(failedId).orElseThrow().getPublishedAt());
    }
}
