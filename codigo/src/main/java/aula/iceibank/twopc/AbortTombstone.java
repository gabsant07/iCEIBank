package aula.iceibank.twopc;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.util.UUID;

@Entity
public class AbortTombstone {
    @Id private UUID id;
    protected AbortTombstone() {}
    AbortTombstone(UUID id) { this.id = id; }
}
