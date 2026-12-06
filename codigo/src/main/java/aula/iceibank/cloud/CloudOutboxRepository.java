package aula.iceibank.cloud;

import org.springframework.data.jpa.repository.JpaRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CloudOutboxRepository extends JpaRepository<CloudOutboxEntry, UUID> {
    List<CloudOutboxEntry> findTop20ByPublishedAtIsNullAndNextAttemptLessThanEqualOrderByNextAttemptAsc(Instant now);
}
