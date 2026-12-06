package aula.iceibank.cloud;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cloud_outbox")
public class CloudOutboxEntry {
    @Id private UUID id;
    @Lob @Column(nullable = false) private String payload;
    private int attempts;
    @Column(nullable = false) private Instant nextAttempt;
    private Instant publishedAt;
    protected CloudOutboxEntry() {}
    public CloudOutboxEntry(UUID id, String payload) {
        this.id = id; this.payload = payload; this.nextAttempt = Instant.now();
    }
    public UUID getId() { return id; }
    public String getPayload() { return payload; }
    public int getAttempts() { return attempts; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getNextAttempt() { return nextAttempt; }
    public void published() { publishedAt = Instant.now(); }
    public void retry() {
        attempts++;
        nextAttempt = Instant.now().plusSeconds(Math.min(300, 1L << Math.min(attempts, 8)));
    }
}
