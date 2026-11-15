package aula.iceibank.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

@Service
public class AgencyTransactions {
    private final VectorClockService clock;
    private final TransactionTemplate transaction;

    public AgencyTransactions(VectorClockService clock, PlatformTransactionManager manager) {
        this.clock = clock;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Pair a local database snapshot with the agency clock through the commit.
     * Callers must not perform inter-agency HTTP or RabbitMQ I/O here.
     */
    public <T> T execute(Supplier<T> work) {
        synchronized (clock) {
            long[] previous = clock.current();
            return transaction.execute(status -> {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int completion) {
                        if (completion == STATUS_ROLLED_BACK) clock.restoreUncommitted(previous);
                    }
                });
                return work.get();
            });
        }
    }
}
