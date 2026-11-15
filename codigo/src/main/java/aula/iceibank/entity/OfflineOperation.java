package aula.iceibank.entity;

import aula.iceibank.dto.SyncOperationRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "offline_operations")
public class OfflineOperation {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String username;
    @Column(nullable = false)
    private long accountNumber;
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private SyncOperationRequest.Type type;
    @Column(nullable = false, precision = 32, scale = 2)
    private BigDecimal amount;

    protected OfflineOperation() {}

    public OfflineOperation(String username, long accountNumber, SyncOperationRequest request) {
        this.id = request.operacaoId();
        this.username = username;
        this.accountNumber = accountNumber;
        this.type = request.tipo();
        this.amount = request.valor();
    }

    public boolean matches(String username, long accountNumber, SyncOperationRequest request) {
        return this.username.equals(username) && this.accountNumber == accountNumber
                && type == request.tipo() && amount.compareTo(request.valor()) == 0;
    }
}
