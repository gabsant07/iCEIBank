package aula.iceibank.twopc;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface AbortRepository extends JpaRepository<AbortTombstone, UUID> {}
