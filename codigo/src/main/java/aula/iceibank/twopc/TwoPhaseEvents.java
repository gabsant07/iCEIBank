package aula.iceibank.twopc;

import java.util.Map;
import java.util.UUID;

/** Called within the financial transaction: adapters must persist, never publish over the network here. */
public interface TwoPhaseEvents {
    void record(String type, UUID txId, Map<String, Object> details);
}
