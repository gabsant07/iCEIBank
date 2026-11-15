package aula.iceibank.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record SyncOperationRequest(
        @NotNull UUID operacaoId,
        @NotNull Type tipo,
        @NotNull @DecimalMin("0.01") @Digits(integer = 30, fraction = 2) BigDecimal valor,
        @NotNull @Size(min = 3, max = 3) long[] vetorConhecido
) {
    public enum Type { DEPOSITO, SAQUE }
}
