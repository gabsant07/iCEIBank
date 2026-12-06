package aula.iceibank.twopc;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface CoordinatorRepository extends JpaRepository<CoordinatorState, UUID> {
    List<CoordinatorState> findByDecision(String decision);
    List<CoordinatorState> findByDebitDeliveredFalseOrCreditDeliveredFalse();
}
