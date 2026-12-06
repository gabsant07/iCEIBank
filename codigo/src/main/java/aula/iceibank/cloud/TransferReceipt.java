package aula.iceibank.cloud;

import java.math.BigDecimal;
import java.util.UUID;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/** Immutable coordinator decision, emitted atomically with its durable journal. */
public record TransferReceipt(UUID txId, String resultado,
                              @JsonSerialize(using = ToStringSerializer.class) long idOrigem,
                              @JsonSerialize(using = ToStringSerializer.class) long idDestino,
                              @JsonSerialize(using = ToStringSerializer.class) BigDecimal valor,
                              int coordenador, String decididaEm) {}
