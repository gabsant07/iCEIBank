package aula.iceibank.service;

import aula.iceibank.entity.Account;
import aula.iceibank.repository.AccountRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class RemoteDebitService {

    private final AccountRepository accountRepository;
    private final AccountService accountService;
    private final VectorClockService clock;
    private final EventLogService logs;
    private final AgencyTransactions agencyTransactions;

    public RemoteDebitService(AccountRepository accountRepository, AccountService accountService,
                              VectorClockService clock, EventLogService logs, AgencyTransactions agencyTransactions) {
        this.accountRepository = accountRepository;
        this.accountService = accountService;
        this.clock = clock;
        this.logs = logs;
        this.agencyTransactions = agencyTransactions;
    }

    public void debitCommitted(long accountNumber, BigDecimal amount) {
        agencyTransactions.execute(() -> {
            Account source = accountService.getLocal(accountNumber);
            accountService.ensureFunds(source, amount);
            source.debit(amount);
            accountRepository.save(source);
            logs.register("REMOTE_TRANSFER_DEBIT", clock.localEvent(), "Debit account=" + accountNumber + ", amount=" + amount);
            return null;
        });
    }
}
