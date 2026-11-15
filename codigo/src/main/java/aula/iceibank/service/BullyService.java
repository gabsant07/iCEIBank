package aula.iceibank.service;

import aula.iceibank.config.BankProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class BullyService {
    public record Status(int idAgencia, Integer liderAtual) {}

    private final int id;
    private final List<Integer> peers;
    private final BullyPeerClient client;
    private final VectorClockService clock;
    private final EventLogService logs;
    private final boolean enabled;
    private final long coordinatorWaitMs;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "bully-election");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean electionQueued = new AtomicBoolean();
    private volatile Integer leader;
    // Accessed only by the worker.
    private long round;

    public BullyService(BankProperties properties, BullyPeerClient client, VectorClockService clock,
                        EventLogService logs, @Value("${bank.bully.enabled:true}") boolean enabled,
                        @Value("${bank.bully.coordinator-wait-ms:4000}") long coordinatorWaitMs) {
        id = properties.getAgencyId();
        peers = properties.getAgencies().keySet().stream().filter(peer -> peer != id).sorted().toList();
        this.client = client;
        this.clock = clock;
        this.logs = logs;
        this.enabled = enabled;
        this.coordinatorWaitMs = coordinatorWaitMs;
        if (coordinatorWaitMs <= 0) throw new IllegalArgumentException("Bully coordinator wait must be positive");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (enabled) requestElection();
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }

    public Status status() {
        return new Status(id, leader);
    }

    public void receiveElection(int origin, long[] vector) {
        if (!enabled) return;
        worker.execute(() -> {
            logs.register("ELEICAO_RECEBIDA", clock.receiveEvent(vector), "origemId=" + origin);
            requestElection();
        });
    }

    public void receiveCoordinator(int coordinator, long[] vector) {
        if (!enabled) return;
        worker.execute(() -> {
            logs.register("LIDER_ANUNCIADO", clock.receiveEvent(vector), "liderId=" + coordinator);
            if (coordinator < id || (leader != null && leader > coordinator)) {
                requestElection();
                return;
            }
            leader = coordinator;
            round++;
        });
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
        leader = null;
        long attempt = ++round;
        logs.register("ELEICAO_INICIADA", clock.localEvent(), "idAgencia=" + id);
        boolean higherAnswered = false;
        for (int peer : peers) {
            if (peer > id) higherAnswered |= send(peer, "eleicao", "origemId");
        }
        if (higherAnswered) {
            worker.schedule(() -> {
                if (round == attempt && leader == null) requestElection();
            }, coordinatorWaitMs, TimeUnit.MILLISECONDS);
            return;
        }
        if (!Integer.valueOf(id).equals(previous)) {
            logs.register("TORNOU_LIDER", clock.localEvent(), "idAgencia=" + id);
        }
        leader = id;
        for (int peer : peers) {
            if (peer < id) send(peer, "coordenador", "liderId");
        }
    }

    private boolean send(int peer, String action, String idField) {
        long[] vector = clock.sendEvent();
        logs.register("BULLY_ENVIO", vector, "acao=" + action + ", destinoId=" + peer);
        return client.send(peer, action, idField, vector);
    }
}
