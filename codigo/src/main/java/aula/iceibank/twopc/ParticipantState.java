package aula.iceibank.twopc;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "two_phase_participants")
public class ParticipantState {
    @Id private String id;
    private UUID txId;
    @Enumerated(EnumType.STRING) private TwoPhaseRequest.Type type;
    private Long accountNumber;
    private BigDecimal amount;
    private Integer coordinator;
    private String state;
    private String refusalReason;
    protected ParticipantState() {}
    ParticipantState(TwoPhaseRequest r, String state) {
        id = key(r); txId = r.txId(); type = r.tipo(); accountNumber = r.contaId();
        amount = r.valor(); coordinator = r.coordenadorId(); this.state = state;
    }
    public static String key(TwoPhaseRequest r) { return r.txId() + ":" + r.tipo(); }
    public boolean matches(TwoPhaseRequest r) {
        return txId.equals(r.txId()) && type == r.tipo() && accountNumber.equals(r.contaId())
                && amount.compareTo(r.valor()) == 0 && coordinator.equals(r.coordenadorId());
    }
    public TwoPhaseRequest request() { return new TwoPhaseRequest(txId, type, accountNumber, amount, coordinator); }
    public String getState() { return state; }
    public String getRefusalReason() { return refusalReason; }
    public void setRefusalReason(String reason) { refusalReason = reason; }
    public void setState(String state) { this.state = state; }
}
