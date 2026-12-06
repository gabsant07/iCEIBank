package aula.iceibank.twopc;

import aula.iceibank.dto.TransferRequest;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "two_phase_coordinators")
public class CoordinatorState {
    @Id private UUID id;
    private Long sourceAccount;
    private Long destinationAccount;
    private BigDecimal amount;
    private int sourceAgency;
    private int destinationAgency;
    private String decision;
    private String abortReason;
    private boolean debitDelivered;
    private boolean creditDelivered;
    private Instant createdAt;
    protected CoordinatorState() {}
    CoordinatorState(TransferRequest r, int sourceAgency, int destinationAgency) {
        id = UUID.randomUUID(); sourceAccount = r.sourceAccount(); destinationAccount = r.destinationAccount();
        amount = r.amount(); this.sourceAgency = sourceAgency; this.destinationAgency = destinationAgency;
        decision = "PENDING"; createdAt = Instant.now();
    }
    public UUID getId() { return id; }
    public Long getSourceAccount() { return sourceAccount; }
    public Long getDestinationAccount() { return destinationAccount; }
    public BigDecimal getAmount() { return amount; }
    public int getSourceAgency() { return sourceAgency; }
    public int getDestinationAgency() { return destinationAgency; }
    public String getDecision() { return decision; }
    public String getAbortReason() { return abortReason; }
    public void setAbortReason(String reason) { abortReason = reason; }
    public void decide(String value) {
        if (!decision.equals("PENDING") && !decision.equals(value)) throw new IllegalStateException("Decision immutable");
        decision = value;
    }
    public boolean delivered(TwoPhaseRequest.Type type) { return type == TwoPhaseRequest.Type.DEBITO ? debitDelivered : creditDelivered; }
    public void markDelivered(TwoPhaseRequest.Type type) { if (type == TwoPhaseRequest.Type.DEBITO) debitDelivered = true; else creditDelivered = true; }
    public boolean complete() { return debitDelivered && creditDelivered; }
    public Instant getCreatedAt() { return createdAt; }
    public TwoPhaseRequest participant(TwoPhaseRequest.Type type, int coordinator) {
        return new TwoPhaseRequest(id, type, type == TwoPhaseRequest.Type.DEBITO ? sourceAccount : destinationAccount,
                amount, coordinator);
    }
}
