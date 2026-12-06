package aula.iceibank.twopc;

import java.math.BigDecimal;
import java.util.UUID;

public record TwoPhaseRequest(UUID txId, Type tipo, Long contaId, BigDecimal valor, Integer coordenadorId) {
    public enum Type { DEBITO, CREDITO }
}
