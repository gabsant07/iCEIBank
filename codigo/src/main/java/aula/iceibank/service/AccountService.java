package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import aula.iceibank.dto.AccountResponse;
import aula.iceibank.dto.CreateAccountRequest;
import aula.iceibank.dto.SyncConflictResponse;
import aula.iceibank.dto.SyncOperationRequest;
import aula.iceibank.entity.Account;
import aula.iceibank.entity.BankTransaction;
import aula.iceibank.entity.OfflineOperation;
import aula.iceibank.entity.TransactionStatus;
import aula.iceibank.entity.TransactionType;
import aula.iceibank.exception.BusinessException;
import aula.iceibank.exception.SyncConflictException;
import aula.iceibank.repository.AccountRepository;
import aula.iceibank.repository.BankTransactionRepository;
import aula.iceibank.repository.OfflineOperationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final BankTransactionRepository transactionRepository;
    private final AgencyRoutingService routingService;
    private final VectorClockService clock;
    private final EventLogService eventLogService;
    private final BankProperties properties;
    private final OfflineOperationRepository offlineOperations;
    private final AgencyTransactions agencyTransactions;

    public AccountService(AccountRepository accountRepository, BankTransactionRepository transactionRepository,
                          AgencyRoutingService routingService, VectorClockService clock,
                          EventLogService eventLogService, BankProperties properties,
                          OfflineOperationRepository offlineOperations, AgencyTransactions agencyTransactions) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.routingService = routingService;
        this.clock = clock;
        this.eventLogService = eventLogService;
        this.properties = properties;
        this.offlineOperations = offlineOperations;
        this.agencyTransactions = agencyTransactions;
    }

    public AccountResponse create(CreateAccountRequest request) {
        routingService.requireLocal(request.accountNumber());
        return agencyTransactions.execute(() -> {
            if (accountRepository.existsById(request.accountNumber())) {
                throw new BusinessException(HttpStatus.CONFLICT, "Account already exists");
            }
            Account account = accountRepository.save(new Account(request.accountNumber(), request.holderName(),
                    request.initialBalance(), properties.getAgencyId()));
            record(TransactionType.ACCOUNT_CREATED, account.getAccountNumber(), request.initialBalance(), "Account created");
            return snapshot(account);
        });
    }

    public AccountResponse find(long accountNumber) {
        routingService.requireLocal(accountNumber);
        return agencyTransactions.execute(() -> snapshot(getLocal(accountNumber)));
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listLocal() {
        return accountRepository.findAllByAgencyId(properties.getAgencyId()).stream()
                .map(AccountResponse::from)
                .toList();
    }

    public AccountResponse deposit(long accountNumber, BigDecimal amount) {
        routingService.requireLocal(accountNumber);
        return agencyTransactions.execute(() -> changeBalance(getLocal(accountNumber), amount, false));
    }

    public AccountResponse withdraw(long accountNumber, BigDecimal amount) {
        routingService.requireLocal(accountNumber);
        return agencyTransactions.execute(() -> changeBalance(getLocal(accountNumber), amount, true));
    }

    public AccountResponse synchronize(long accountNumber, String username, SyncOperationRequest request) {
        routingService.requireLocal(accountNumber);
        try {
            VectorClockService.validate(request.vetorConhecido());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
        return agencyTransactions.execute(() -> {
            Account account = getLocal(accountNumber);
            var previous = offlineOperations.findById(request.operacaoId());
            if (previous.isPresent()) {
                if (!previous.get().matches(username, accountNumber, request)) {
                    throw new BusinessException(HttpStatus.CONFLICT, "Operation ID already used for a different operation");
                }
                return snapshot(account);
            }
            long[] current = clock.current();
            if (VectorClockService.compare(request.vetorConhecido(), current) != VectorClockService.Relation.EQUAL) {
                throw new SyncConflictException(new SyncConflictResponse(
                        "Agency state has changed since the operation was recorded",
                        request.vetorConhecido(), current, AccountResponse.from(account, current)));
            }
            AccountResponse result = changeBalance(account, request.valor(), request.tipo() == SyncOperationRequest.Type.SAQUE);
            offlineOperations.save(new OfflineOperation(username, accountNumber, request));
            return result;
        });
    }

    @Transactional(readOnly = true)
    public List<BankTransaction> history(long accountNumber) {
        routingService.requireLocal(accountNumber);
        getLocal(accountNumber);
        return transactionRepository.findBySourceAccountOrDestinationAccountOrderByCreatedAtDesc(accountNumber, accountNumber);
    }

    Account getLocal(long accountNumber) {
        return accountRepository.findById(accountNumber)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    void ensureFunds(Account account, BigDecimal amount) {
        if (account.getAvailableBalance().compareTo(amount) < 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds");
        }
    }

    private AccountResponse snapshot(Account account) {
        return AccountResponse.from(account, clock.current());
    }

    private AccountResponse changeBalance(Account account, BigDecimal amount, boolean withdrawal) {
        if (withdrawal) {
            ensureFunds(account, amount);
            account.debit(amount);
            record(TransactionType.WITHDRAWAL, account.getAccountNumber(), amount, "Withdrawal completed");
        } else {
            account.credit(amount);
            record(TransactionType.DEPOSIT, account.getAccountNumber(), amount, "Deposit completed");
        }
        return snapshot(account);
    }

    private void record(TransactionType type, Long source, BigDecimal amount, String message) {
        long[] timestamp = clock.localEvent();
        transactionRepository.save(new BankTransaction(type, source, null, amount, TransactionStatus.COMPLETED,
                properties.getAgencyId(), timestamp, message));
        eventLogService.register(type.name(), timestamp, message + ", account=" + source);
    }
}
