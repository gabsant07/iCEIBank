package aula.iceibank.repository;

import aula.iceibank.entity.OfflineOperation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface OfflineOperationRepository extends JpaRepository<OfflineOperation, UUID> {}
