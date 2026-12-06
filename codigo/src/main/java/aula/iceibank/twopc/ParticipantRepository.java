package aula.iceibank.twopc;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ParticipantRepository extends JpaRepository<ParticipantState, String> {
    List<ParticipantState> findByState(String state);
}
