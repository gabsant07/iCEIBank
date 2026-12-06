package aula.iceibank.twopc;

import aula.iceibank.config.BankProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.nio.file.*;
import java.util.UUID;

@Component
public class TwoPhaseFaults {
    private final String point;
    private final String transaction;
    private final Path directory;
    public TwoPhaseFaults(BankProperties bank,
                          @Value("${bank.twopc.fail-point:}") String point,
                          @Value("${bank.twopc.fail-tx-id:}") String transaction) {
        this.point = point; this.transaction = transaction; directory = Path.of(bank.getEventDirectory());
    }
    public void hit(String candidate, UUID id) {
        String configured = switch (point.toUpperCase(java.util.Locale.ROOT)) {
            case "APOS_PREPARAR", "APOS_PREPARE", "COORDENADOR-ANTES-DE-DECIDIR" -> "AFTER_PREPARE";
            case "APOS_DECISAO", "APOS_COMMIT_LOG", "COORDENADOR-APOS-DECIDIR" -> "AFTER_DECISION";
            case "APOS_PRIMEIRO_COMMIT" -> "AFTER_FIRST_COMMIT";
            case "ANTES_RESPOSTA" -> "BEFORE_RESPONSE";
            case "PARTICIPANTE-APOS-VOTAR" -> "PARTICIPANT_AFTER_VOTE";
            case "PARTICIPANTE-ANTES-DE-APLICAR" -> "PARTICIPANT_BEFORE_APPLY";
            default -> point;
        };
        if (!candidate.equalsIgnoreCase(configured) || (!transaction.isBlank() && !transaction.equals(id.toString()))) return;
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(".fault-" + candidate), id.toString(),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        } catch (FileAlreadyExistsException alreadyTriggered) { return;
        } catch (java.io.IOException exception) { throw new IllegalStateException("Cannot persist crash-once marker", exception); }
        Runtime.getRuntime().halt(88);
    }
}
