package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import aula.iceibank.exception.BusinessException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

@Service
public class BullyService {
    public record Status(int idAgencia, Integer liderAtual) {}

    private final int id;
    private final List<Integer> peers;
    private final BullyPeerClient client;
    private final VectorClockService clock;
    private final EventLogService logs;
    private final AgencyTransactions transactions;
    private final boolean enabled;
    private final long coordinatorWaitMs;
    private final long heartbeatMs;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "bully-election");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean electionQueued = new AtomicBoolean();
    private volatile Integer leader;
    private volatile boolean ready;
    // Accessed only by the worker.
    private long round;
    private boolean waitingForCoordinator;

    public BullyService(BankProperties properties, BullyPeerClient client, VectorClockService clock,
                        EventLogService logs, AgencyTransactions transactions,
                        @Value("${bank.bully.enabled:true}") boolean enabled,
                        @Value("${bank.bully.coordinator-wait-ms:4000}") long coordinatorWaitMs,
                        @Value("${bank.bully.heartbeat-ms:3000}") long heartbeatMs) {
        id = properties.getAgencyId();
        peers = properties.getAgencies().keySet().stream().filter(peer -> peer != id).sorted().toList();
        this.client = client;
        this.clock = clock;
        this.logs = logs;
        this.transactions = transactions;
        this.enabled = enabled;
        this.coordinatorWaitMs = coordinatorWaitMs;
        this.heartbeatMs = heartbeatMs;
        if (coordinatorWaitMs <= 0 || heartbeatMs <= 0) {
            throw new IllegalArgumentException("Bully coordinator wait and heartbeat must be positive");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) return;
        ready = true;
        requestElection();
        worker.scheduleWithFixedDelay(this::heartbeatSafely, heartbeatMs, heartbeatMs, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void stop() {
        ready = false;
        worker.shutdownNow();
    }

    public Status status() {
        return new Status(id, leader);
    }

    public void receiveElection(int origin, long[] vector) {
        if (!enabled) return;
        requireReady();
        worker.execute(() -> {
            record("ELEICAO_RECEBIDA", () -> clock.receiveEvent(vector), "origemId=" + origin);
            requestElection();
        });
    }

    public void receiveCoordinator(int coordinator, long[] vector) {
        if (!enabled) return;
        requireReady();
        worker.execute(() -> {
            record("LIDER_ANUNCIADO", () -> clock.receiveEvent(vector), "liderId=" + coordinator);
            if (coordinator < id || (leader != null && leader > coordinator)) {
                requestElection();
                return;
            }
            leader = coordinator;
            waitingForCoordinator = false;
            round++;
        });
    }

    private void requireReady() {
        if (!ready) throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "Agency is starting or stopping");
    }

    private void requestElection() {
        if (!electionQueued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            electionQueued.set(false);
            elect();
        });
    }

    private void elect() {
        Integer previous = leader;
        long attempt = ++round;
        record("ELEICAO_INICIADA", clock::localEvent, "idAgencia=" + id);
        boolean higherAnswered = false;
        for (int peer : peers) {
            if (peer > id) higherAnswered |= send(peer, "eleicao", "origemId");
        }
        if (higherAnswered) {
            leader = null;
            waitingForCoordinator = true;
            worker.schedule(() -> {
                if (round == attempt && leader == null) {
                    waitingForCoordinator = false;
                    requestElection();
                }
            }, coordinatorWaitMs, TimeUnit.MILLISECONDS);
            return;
        }
        waitingForCoordinator = false;
        if (!Integer.valueOf(id).equals(previous)) {
            record("TORNOU_LIDER", clock::localEvent, "idAgencia=" + id);
        }
        leader = id;
        for (int peer : peers) {
            if (peer < id) send(peer, "coordenador", "liderId");
        }
    }

    private void heartbeatSafely() {
        try {
            heartbeat();
        } catch (RuntimeException exception) {
            // An unexpected local error must not cancel the recurring task.
            org.slf4j.LoggerFactory.getLogger(BullyService.class).warn("Bully heartbeat failed", exception);
        }
    }

    private void heartbeat() {
        Integer known = leader;
        if (known == null) {
            if (!waitingForCoordinator) requestElection();
            return;
        }
        if (known != id) {
            Status reply = client.status(known);
            if (reply == null) {
                leader = null;
                record("LIDER_NAO_RESPONDEU", clock::localEvent, "liderId=" + known);
                requestElection();
                return;
            }
            // A null reply leader means the queried peer is still electing.
            if (reply.liderAtual() != null && !known.equals(reply.liderAtual())) {
                requestElection();
                return;
            }
        }
        // Reconcile after a partition even when the lower-ID leader never restarted.
        for (int peer : peers) {
            if (peer > known && client.status(peer) != null) {
                requestElection();
                return;
            }
        }
    }

    private boolean send(int peer, String action, String idField) {
        long[] vector = record("BULLY_ENVIO", clock::sendEvent, "acao=" + action + ", destinoId=" + peer);
        return client.send(peer, action, idField, vector);
    }

    private long[] record(String type, Supplier<long[]> tick, String details) {
        return transactions.execute(() -> {
            long[] vector = tick.get();
            logs.register(type, vector, details);
            return vector;
        });
    }
}
