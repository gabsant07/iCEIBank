package aula.iceibank.service;

import aula.iceibank.dto.TransferRequest;
import aula.iceibank.entity.Account;
import aula.iceibank.repository.AccountRepository;
import aula.iceibank.twopc.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.math.BigDecimal;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:twopc-test;DB_CLOSE_DELAY=-1")
class TwoPhaseServiceTest {
    @Autowired TwoPhaseService service;
    @Autowired AccountRepository accounts;
    @Autowired AccountService banking;
    @Autowired CoordinatorRepository coordinators;
    @Autowired AgencyTransactions transactions;
    @MockitoBean TwoPhaseFaults faults;

    private TwoPhaseRequest request(long account, TwoPhaseRequest.Type type, int amount) {
        return new TwoPhaseRequest(UUID.randomUUID(), type, account, BigDecimal.valueOf(amount), 0);
    }
    @Test void reservationsProtectFundsUntilIdempotentCommit() {
        accounts.save(new Account(900L,"2PC",new BigDecimal("100.00"),0));
        var request = request(900, TwoPhaseRequest.Type.DEBITO, 60);
        assertEquals("YES", service.prepare(request));
        assertEquals("YES", service.prepare(request));
        assertEquals(0, accounts.findById(900L).orElseThrow().getReserved().compareTo(BigDecimal.valueOf(60)));
        assertThrows(aula.iceibank.exception.BusinessException.class, () -> banking.withdraw(900,BigDecimal.valueOf(41)));
        assertEquals("NO", service.prepare(request(900,TwoPhaseRequest.Type.DEBITO,41)));
        assertEquals("COMMIT", service.apply(request,"COMMIT"));
        assertEquals("COMMIT", service.apply(request,"COMMIT"));
        assertEquals(0, accounts.findById(900L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(40)));
        assertEquals(0, accounts.findById(900L).orElseThrow().getReserved().signum());
        assertThrows(aula.iceibank.exception.BusinessException.class, () -> service.apply(request,"ABORT"));
    }
    @Test void abortReleasesAndUnknownAbortPreventsDelayedPrepare() {
        accounts.save(new Account(903L,"2PC",BigDecimal.valueOf(100),0));
        var request = request(903,TwoPhaseRequest.Type.DEBITO,20);
        service.prepare(request);
        service.apply(request,"ABORT");
        assertEquals("ABORT", service.apply(request,"ABORT"));
        assertEquals(0,accounts.findById(903L).orElseThrow().getReserved().signum());
        var delayed = request(903,TwoPhaseRequest.Type.DEBITO,10);
        service.applyAll(delayed.txId(),"ABORT");
        assertEquals("NO",service.prepare(delayed));
        assertThrows(aula.iceibank.exception.BusinessException.class, () -> service.apply(delayed,"COMMIT"));
    }
    @Test void bindingsRejectReusedIdsAndCreditIsOnlyAppliedAtCommit() {
        accounts.save(new Account(906L,"2PC",BigDecimal.TEN,0));
        var request = request(906,TwoPhaseRequest.Type.CREDITO,25);
        assertEquals("YES",service.prepare(request));
        assertEquals(0,accounts.findById(906L).orElseThrow().getBalance().compareTo(BigDecimal.TEN));
        assertThrows(aula.iceibank.exception.BusinessException.class, () -> service.prepare(new TwoPhaseRequest(
                request.txId(),request.tipo(),request.contaId(),BigDecimal.ONE,0)));
        service.apply(request,"COMMIT");
        assertEquals(0,accounts.findById(906L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(35)));
    }
    @Test void coordinatorPersistsDecisionBeforeDeliveringAndCanRecoverPrepared() {
        accounts.save(new Account(909L,"Source",BigDecimal.valueOf(50),0));
        accounts.save(new Account(912L,"Destination",BigDecimal.TEN,0));
        doAnswer(call -> {
            UUID id = call.getArgument(1);
            assertEquals("COMMIT",coordinators.findById(id).orElseThrow().getDecision());
            assertEquals(0,accounts.findById(909L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(50)));
            return null;
        }).when(faults).hit(eq("AFTER_DECISION"),any());
        var result = service.coordinate(new TransferRequest(909L,912L,BigDecimal.valueOf(12)));
        assertEquals("COMPLETED",result.get("status"));
        assertEquals("COMMIT",result.get("resultado"));
        assertEquals(0,accounts.findById(909L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(38)));
        assertEquals(0,accounts.findById(912L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(22)));
    }
    @Test void insufficientFundsAbortsWithoutChangingEitherBalance() {
        accounts.save(new Account(915L,"Source",BigDecimal.ONE,0));
        accounts.save(new Account(918L,"Destination",BigDecimal.TEN,0));
        var result = service.coordinate(new TransferRequest(915L,918L,BigDecimal.valueOf(12)));
        assertEquals("ABORT",result.get("resultado"));
        assertEquals(0,accounts.findById(915L).orElseThrow().getBalance().compareTo(BigDecimal.ONE));
        assertEquals(0,accounts.findById(918L).orElseThrow().getBalance().compareTo(BigDecimal.TEN));
    }
    @Test void unknownTransactionQueryPresumesAbortAndRejectsDelayedPrepare() {
        accounts.save(new Account(921L,"Source",BigDecimal.valueOf(50),0));
        var request = request(921,TwoPhaseRequest.Type.DEBITO,10);
        assertEquals("ABORT",service.status(request.txId()).get("decisao"));
        assertEquals("NO",service.prepare(request));
        assertEquals(0,accounts.findById(921L).orElseThrow().getReserved().signum());
    }
    @Test void presumedAbortRecoveryResolvesUndecidedCoordinatorAndReleasesReservations() {
        accounts.save(new Account(924L,"Source",BigDecimal.valueOf(50),0));
        accounts.save(new Account(927L,"Destination",BigDecimal.TEN,0));
        doThrow(new IllegalStateException("Simulated process interruption")).when(faults).hit(eq("AFTER_PREPARE"),any());
        assertThrows(IllegalStateException.class,
                () -> service.coordinate(new TransferRequest(924L,927L,BigDecimal.valueOf(12))));
        assertEquals(0,accounts.findById(924L).orElseThrow().getReserved().compareTo(BigDecimal.valueOf(12)));
        service.recoverBeforeTraffic();
        service.recover();
        assertEquals(0,accounts.findById(924L).orElseThrow().getReserved().signum());
        assertEquals(0,accounts.findById(924L).orElseThrow().getBalance().compareTo(BigDecimal.valueOf(50)));
        assertEquals(0,accounts.findById(927L).orElseThrow().getBalance().compareTo(BigDecimal.TEN));
    }
}
