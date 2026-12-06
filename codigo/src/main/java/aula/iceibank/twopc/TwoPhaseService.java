package aula.iceibank.twopc;

import aula.iceibank.config.BankProperties;
import aula.iceibank.cloud.CloudOutboxService;
import aula.iceibank.cloud.TransferReceipt;
import aula.iceibank.dto.TransferRequest;
import aula.iceibank.entity.*;
import aula.iceibank.exception.BusinessException;
import aula.iceibank.repository.AccountRepository;
import aula.iceibank.repository.BankTransactionRepository;
import aula.iceibank.service.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.DependsOn;
import org.springframework.web.client.RestClient;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

@Service
@DependsOn("dataInitializer")
public class TwoPhaseService {
    private final CoordinatorRepository coordinators;
    private final ParticipantRepository participants;
    private final AbortRepository aborts;
    private final AccountRepository accounts;
    private final BankTransactionRepository bankTransactions;
    private final AgencyTransactions transactions;
    private final VectorClockService clock;
    private final EventLogService logs;
    private final BankProperties bank;
    private final ObjectProvider<TwoPhaseEvents> events;
    private final ObjectProvider<CloudOutboxService> cloud;
    private final TwoPhaseFaults faults;
    private final RestClient client;
    private final long retryInterval;
    private final ScheduledExecutorService retries = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "two-phase-recovery"); thread.setDaemon(true); return thread;
    });
    private final Set<UUID> blockedLogged = ConcurrentHashMap.newKeySet();

    public TwoPhaseService(CoordinatorRepository coordinators, ParticipantRepository participants, AbortRepository aborts,
                           AccountRepository accounts, BankTransactionRepository bankTransactions,
                           AgencyTransactions transactions, VectorClockService clock, EventLogService logs,
                           BankProperties bank, ObjectProvider<TwoPhaseEvents> events, ObjectProvider<CloudOutboxService> cloud, TwoPhaseFaults faults,
                           @Value("${bank.twopc.timeout-ms:1500}") long timeout,
                           @Value("${bank.twopc.retry-interval-ms:2000}") long retryInterval) {
        this.coordinators = coordinators; this.participants = participants; this.aborts = aborts; this.accounts = accounts;
        this.bankTransactions = bankTransactions; this.transactions = transactions; this.clock = clock;
        this.logs = logs; this.bank = bank; this.events = events; this.cloud = cloud; this.faults = faults;
        if (timeout <= 0 || retryInterval <= 0) throw new IllegalArgumentException("2PC timeout and retry interval must be positive");
        this.retryInterval = retryInterval;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(timeout)); factory.setReadTimeout(Duration.ofMillis(timeout));
        client = RestClient.builder().requestFactory(factory).build();
    }

    @PostConstruct public void recoverBeforeTraffic() {
        transactions.execute(() -> {
            for (CoordinatorState transaction : coordinators.findByDecision("PENDING")) decide(transaction, "ABORT");
            return null;
        });
    }

    @EventListener(ApplicationReadyEvent.class) public void startRecovery() {
        retries.scheduleWithFixedDelay(() -> {
            try { recover(); } catch (RuntimeException error) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("2PC retry failed", error);
            }
        }, retryInterval, retryInterval, TimeUnit.MILLISECONDS);
    }
    @PreDestroy public void stop() { retries.shutdownNow(); }

    public Map<String,Object> coordinate(TransferRequest request) {
        if (request.sourceAccount() == null || request.destinationAccount() == null || request.amount() == null
                || request.amount().compareTo(new BigDecimal("0.01")) < 0
                || request.amount().scale() > 2 || request.sourceAccount().equals(request.destinationAccount()))
            throw bad("Invalid transfer");
        int source = owner(request.sourceAccount()), destination = owner(request.destinationAccount());
        CoordinatorState transaction = transactions.execute(() -> coordinators.save(new CoordinatorState(request, source, destination)));
        String reason = "Participante não respondeu dentro do prazo ou recusou a preparação";
        try {
            reason = prepareAt(source, transaction.participant(TwoPhaseRequest.Type.DEBITO, bank.getAgencyId()));
            if (reason == null) reason = prepareAt(destination, transaction.participant(TwoPhaseRequest.Type.CREDITO, bank.getAgencyId()));
        } catch (RuntimeException unavailable) {
            reason = "Participante não respondeu dentro do prazo ou recusou a preparação";
        }
        faults.hit("AFTER_PREPARE", transaction.getId());
        final String decision = reason == null ? "COMMIT" : "ABORT";
        final String abortReason = reason;
        transactions.execute(() -> {
            var saved = coordinators.findById(transaction.getId()).orElseThrow();
            saved.setAbortReason(abortReason); decide(saved, decision); return null;
        });
        faults.hit("AFTER_DECISION", transaction.getId());
        deliver(transaction.getId(), true);
        faults.hit("BEFORE_RESPONSE", transaction.getId());
        return status(transaction.getId());
    }

    private void decide(CoordinatorState transaction, String decision) {
        transaction.decide(decision);
        coordinators.save(transaction);
        log("2PC_DECISAO", transaction.getId(), "decisao=" + decision);
        String decidedAt = Instant.now().toString();
        cloud.ifAvailable(outbox -> outbox.enqueue(new TransferReceipt(transaction.getId(), decision,
                transaction.getSourceAccount(), transaction.getDestinationAccount(), transaction.getAmount(),
                bank.getAgencyId(), decidedAt)));
        events.ifAvailable(adapter -> adapter.record("2PC_DECISAO", transaction.getId(), Map.of(
                "txId", transaction.getId().toString(), "resultado", decision,
                "idOrigem", transaction.getSourceAccount(), "idDestino", transaction.getDestinationAccount(),
                "valor", transaction.getAmount(), "coordenador", bank.getAgencyId(), "decididaEm", decidedAt)));
    }

    public String prepare(TwoPhaseRequest request) {
        validate(request);
        String vote = transactions.execute(() -> {
            if (aborts.existsById(request.txId())) return "NO";
            var old = participants.findById(ParticipantState.key(request));
            if (old.isPresent()) { requireMatch(old.get(), request); return old.get().getState().equals("ABORT") ? "NO" : "YES"; }
            var account = accounts.findById(request.contaId()).orElse(null);
            if (account == null || (request.tipo() == TwoPhaseRequest.Type.DEBITO
                    && account.getAvailableBalance().compareTo(request.valor()) < 0)) {
                var refused = new ParticipantState(request, "ABORT");
                refused.setRefusalReason(account == null ? "Conta não encontrada" : "Saldo disponível insuficiente");
                participants.save(refused);
                log("2PC_VOTO_NAO", request.txId(), request.tipo().name());
                return "NO";
            }
            if (request.tipo() == TwoPhaseRequest.Type.DEBITO) account.reserve(request.valor());
            participants.save(new ParticipantState(request, "PREPARED"));
            log("2PC_PREPARADO", request.txId(), request.tipo().name());
            return "YES";
        });
        faults.hit("PARTICIPANT_AFTER_VOTE", request.txId());
        return vote;
    }

    public String apply(TwoPhaseRequest request, String decision) {
        validate(request);
        if (!Set.of("COMMIT", "ABORT").contains(decision)) throw bad("Invalid decision");
        faults.hit("PARTICIPANT_BEFORE_APPLY", request.txId());
        return transactions.execute(() -> applyWithinTransaction(request, decision));
    }
    public String refusalReason(TwoPhaseRequest request) {
        return transactions.execute(() -> participants.findById(ParticipantState.key(request))
                .map(ParticipantState::getRefusalReason).orElse("Transação previamente abortada"));
    }
    private String applyWithinTransaction(TwoPhaseRequest request, String decision) {
            if (decision.equals("COMMIT") && aborts.existsById(request.txId())) throw conflict("Transaction already aborted");
            var previous = participants.findById(ParticipantState.key(request));
            if (previous.isEmpty()) {
                if (decision.equals("COMMIT")) throw conflict("Unknown prepare");
                participants.save(new ParticipantState(request, "ABORT")); return "ABORT";
            }
            ParticipantState state = previous.get();
            requireMatch(state, request);
            if (state.getState().equals(decision)) return decision;
            if (!state.getState().equals("PREPARED")) throw conflict("Final participant decision is immutable");
            var account = accounts.findById(request.contaId()).orElseThrow(() -> conflict("Prepared account disappeared"));
            if (request.tipo() == TwoPhaseRequest.Type.DEBITO) {
                account.release(request.valor());
                if (decision.equals("COMMIT")) account.debit(request.valor());
            } else if (decision.equals("COMMIT")) account.credit(request.valor());
            state.setState(decision);
            if (decision.equals("COMMIT")) {
                UUID id = UUID.nameUUIDFromBytes(ParticipantState.key(request).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                bankTransactions.save(new BankTransaction(id,
                        request.tipo() == TwoPhaseRequest.Type.DEBITO ? TransactionType.REMOTE_TRANSFER_SENT : TransactionType.REMOTE_TRANSFER_RECEIVED,
                        request.tipo() == TwoPhaseRequest.Type.DEBITO ? request.contaId() : null,
                        request.tipo() == TwoPhaseRequest.Type.CREDITO ? request.contaId() : null,
                        request.valor(), TransactionStatus.COMPLETED, bank.getAgencyId(), clock.localEvent(),
                        "2PC " + request.txId() + " committed"));
            }
            log("2PC_" + decision, request.txId(), request.tipo().name());
            return decision;
    }

    public void applyAll(UUID id, String decision) {
        if (id == null) throw bad("Missing transaction ID");
        if (!Set.of("COMMIT", "ABORT").contains(decision)) throw bad("Invalid decision");
        faults.hit("PARTICIPANT_BEFORE_APPLY", id);
        transactions.execute(() -> {
            var states = participants.findAll().stream().filter(p -> p.request().txId().equals(id)).toList();
            if (states.isEmpty() && decision.equals("COMMIT")) throw conflict("Unknown prepare");
            if (decision.equals("ABORT")) {
                if (states.stream().anyMatch(p -> p.getState().equals("COMMIT"))) throw conflict("Commit already applied");
                aborts.save(new AbortTombstone(id));
            }
            for (var p : states) applyWithinTransaction(p.request(), decision);
            return null;
        });
    }

    public Map<String,Object> status(UUID id) {
        return transactions.execute(() -> {
            var coordinator = coordinators.findById(id);
            if (coordinator.isPresent()) return response(coordinator.get());
            var states = participants.findAll().stream().filter(p -> p.request().txId().equals(id)).toList();
            if (states.isEmpty() && !aborts.existsById(id)) aborts.save(new AbortTombstone(id));
            return Map.of("txId", id, "decisao", states.isEmpty() ? "ABORT" : states.getFirst().getState(),
                    "participantes", states.stream().map(p -> Map.of("tipo", p.request().tipo(), "estado", p.getState())).toList());
        });
    }
    public List<Map<String,Object>> all() {
        return transactions.execute(() -> {
            List<Map<String,Object>> result = new ArrayList<>();
            for (var c : coordinators.findAll()) {
                Map<String,Object> row = response(c); row.put("papel", "COORDENADOR");
                row.put("vetorAtual", clock.current()); result.add(row);
            }
            for (var p : participants.findAll()) {
                var r = p.request();
                result.add(Map.of("txId", r.txId(), "papel", "PARTICIPANTE", "tipo", r.tipo(), "idConta", r.contaId(),
                        "valor", r.valor(), "coordenador", r.coordenadorId(), "estado", p.getState(), "vetorAtual", clock.current()));
            }
            return result;
        });
    }
    public long[] sendReply(UUID id) { return dispatch(id, "REPLY", bank.getAgencyId()); }
    public void receiveReply(UUID id, Object raw) {
        if (!(raw instanceof List<?> components)) return;
        try {
            long[] vector = components.stream().mapToLong(value -> ((Number) value).longValue()).toArray();
            VectorClockService.validate(vector);
            transactions.execute(() -> logs.register("2PC_RESPOSTA_RECEBIDA", clock.receiveEvent(vector), "txId=" + id));
        } catch (IllegalArgumentException | ClassCastException invalid) {
            throw bad("Invalid reply vector");
        }
    }
    private Map<String,Object> response(CoordinatorState c) {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id", c.getId()); result.put("txId", c.getId());
        result.put("type", c.getSourceAgency() == c.getDestinationAgency() ? "LOCAL_TRANSFER" : "REMOTE_TRANSFER_SENT");
        result.put("sourceAccount", c.getSourceAccount()); result.put("destinationAccount", c.getDestinationAccount());
        result.put("amount", c.getAmount()); result.put("status", c.getDecision().equals("COMMIT") ? (c.complete() ? "COMPLETED" : "PENDING") : c.getDecision().equals("ABORT") ? "ABORTED" : "PENDING");
        result.put("resultado", c.getDecision()); result.put("decisao", c.getDecision()); result.put("agencyId", bank.getAgencyId());
        result.put("timestampVetorial", clock.current()); result.put("lamportTimestamp", VectorClockService.rank(clock.current()));
        result.put("createdAt", c.getCreatedAt()); result.put("message", "2PC " + c.getDecision());
        if (c.getDecision().equals("ABORT")) {
            String reason = c.getAbortReason() == null ? "Aborto presumido após recuperação" : c.getAbortReason();
            result.put("motivos", List.of(reason)); result.put("message", reason);
        }
        return result;
    }
    private String prepareAt(int agency, TwoPhaseRequest request) {
        if (agency == bank.getAgencyId()) return prepare(request).equals("YES") ? null : refusalReason(request);
        long[] vector = dispatch(request.txId(), "PREPARE", agency);
        Map<?,?> reply = client.post().uri(bank.agencyUrl(agency) + "/2pc/preparar")
                .header("X-Agency-Key", bank.getInternalApiKey()).body(Map.of("txId", request.txId(),
                        "operacao", Map.of("tipo", request.tipo(), "idConta", request.contaId(), "valor", request.valor()),
                        "coordenador", request.coordenadorId(), "vetorEnvio", vector)).retrieve().body(Map.class);
        if (reply != null) receiveReply(request.txId(), reply.get("vetorEnvio"));
        return reply != null && ("YES".equals(reply.get("voto")) || "SIM".equals(reply.get("voto")))
                ? null : "Agência " + agency + ": " + (reply == null ? "Sem voto" : reply.get("motivo"));
    }
    private boolean deliverAt(int agency, TwoPhaseRequest request, String decision) {
        try {
            if (agency == bank.getAgencyId()) apply(request, decision);
            else {
                Map<?,?> reply = client.post().uri(bank.agencyUrl(agency) + "/2pc/decidir").header("X-Agency-Key", bank.getInternalApiKey())
                    .body(Map.of("txId", request.txId(), "decisao", decision, "vetorEnvio", dispatch(request.txId(), decision, agency),
                            "operacao", Map.of("tipo",request.tipo(),"idConta",request.contaId(),"valor",request.valor()),
                            "coordenador", request.coordenadorId())).retrieve().body(Map.class);
                if (reply != null) receiveReply(request.txId(), reply.get("vetorEnvio"));
            }
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }
    private void deliver(UUID id, boolean inject) {
        for (var type : TwoPhaseRequest.Type.values()) {
            CoordinatorState transaction = transactions.execute(() -> coordinators.findById(id).orElseThrow());
            if (transaction.getDecision().equals("PENDING") || transaction.delivered(type)) continue;
            int agency = type == TwoPhaseRequest.Type.DEBITO ? transaction.getSourceAgency() : transaction.getDestinationAgency();
            if (deliverAt(agency, transaction.participant(type, bank.getAgencyId()), transaction.getDecision()))
                transactions.execute(() -> { coordinators.findById(id).orElseThrow().markDelivered(type); return null; });
            if (inject && type == TwoPhaseRequest.Type.DEBITO) faults.hit("AFTER_FIRST_COMMIT", id);
        }
    }
    public void recover() {
        for (var c : coordinators.findByDebitDeliveredFalseOrCreditDeliveredFalse()) deliver(c.getId(), false);
        for (var p : participants.findByState("PREPARED")) {
            TwoPhaseRequest request = p.request();
            try {
                String decision;
                if (request.coordenadorId() == bank.getAgencyId()) {
                    decision = coordinators.findById(request.txId()).map(CoordinatorState::getDecision).orElse("ABORT");
                } else {
                    Map<?,?> status = client.get().uri(bank.agencyUrl(request.coordenadorId()) + "/2pc/status/" + request.txId())
                            .header("X-Agency-Key", bank.getInternalApiKey()).retrieve().body(Map.class);
                    decision = status == null ? "PENDING" : String.valueOf(status.get("decisao"));
                }
                if (Set.of("COMMIT", "ABORT").contains(decision)) {
                    apply(request, decision);
                    blockedLogged.remove(request.txId());
                    transactions.execute(() -> {
                        log("2PC_RESOLVIDA_POR_CONSULTA", request.txId(), "decisao=" + decision
                                + ", coordenador=" + request.coordenadorId()); return null;
                    });
                } else blocked(request);
            } catch (RuntimeException unavailable) { blocked(request); }
        }
    }
    private void blocked(TwoPhaseRequest request) {
        if (!blockedLogged.add(request.txId())) return;
        try {
            transactions.execute(() -> {
                log("2PC_BLOQUEADA_AGUARDANDO_COORDENADOR", request.txId(), "coordenador=" + request.coordenadorId());
                return null;
            });
        } catch (RuntimeException unavailable) {
            blockedLogged.remove(request.txId());
        }
    }
    private int owner(long account) { return Math.floorMod(account, 3); }
    private long[] dispatch(UUID id, String action, int agency) {
        return transactions.execute(() -> {
            long[] vector = clock.sendEvent();
            logs.register("2PC_ENVIO", vector, "txId=" + id + ", acao=" + action + ", destino=" + agency);
            return vector;
        });
    }
    private void validate(TwoPhaseRequest r) {
        if (r == null || r.txId() == null || r.tipo() == null || r.contaId() == null || r.valor() == null
                || r.valor().compareTo(new BigDecimal("0.01")) < 0 || r.valor().scale() > 2
                || r.coordenadorId() == null || !bank.getAgencies().containsKey(r.coordenadorId())
                || owner(r.contaId()) != bank.getAgencyId()) throw bad("Invalid participant operation");
    }
    private void requireMatch(ParticipantState p, TwoPhaseRequest r) { if (!p.matches(r)) throw conflict("Transaction ID already bound to another operation"); }
    private void log(String type, UUID id, String details) { logs.register(type, clock.localEvent(), "txId=" + id + ", " + details); }
    private BusinessException bad(String message) { return new BusinessException(HttpStatus.BAD_REQUEST, message); }
    private BusinessException conflict(String message) { return new BusinessException(HttpStatus.CONFLICT, message); }
}
