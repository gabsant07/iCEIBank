package aula.iceibank.twopc;

import aula.iceibank.dto.TransferRequest;
import aula.iceibank.security.InternalAgencySecurityService;
import aula.iceibank.service.AgencyTransactions;
import aula.iceibank.service.EventLogService;
import aula.iceibank.service.VectorClockService;
import aula.iceibank.service.BullyService;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/2pc")
public class TwoPhaseController {
    public record Operation(TwoPhaseRequest.Type tipo, Long idConta, BigDecimal valor) {}
    public record Prepare(UUID txId, Operation operacao, Integer coordenador, long[] vetorEnvio) {}
    public record Decide(UUID txId, String decisao, Operation operacao, Integer coordenador, long[] vetorEnvio) {}
    public record Coordinate(@JsonAlias("idOrigem") Long sourceAccount, @JsonAlias("idDestino") Long destinationAccount,
                             @JsonAlias("valor") BigDecimal amount) {}
    private final TwoPhaseService service;
    private final InternalAgencySecurityService security;
    private final AgencyTransactions transactions;
    private final VectorClockService clock;
    private final EventLogService logs;
    private final BullyService bully;
    public TwoPhaseController(TwoPhaseService service, InternalAgencySecurityService security,
                              AgencyTransactions transactions, VectorClockService clock, EventLogService logs, BullyService bully) {
        this.service = service; this.security = security; this.transactions = transactions; this.clock = clock; this.logs = logs;
        this.bully = bully;
    }
    private void authenticate(HttpHeaders headers) {
        String key = headers.getFirst("x-token-interno");
        security.validate(key == null ? headers.getFirst("X-Agency-Key") : key);
    }
    private void receive(UUID id, long[] vector) {
        if (id == null) throw new aula.iceibank.exception.BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "Missing transaction ID");
        if (vector == null) {
            transactions.execute(() -> logs.register("2PC_RECEBIDO", clock.localEvent(), "txId=" + id));
            return;
        }
        try { VectorClockService.validate(vector); }
        catch (IllegalArgumentException invalid) {
            throw new aula.iceibank.exception.BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
        transactions.execute(() -> logs.register("2PC_RECEBIDO", clock.receiveEvent(vector), "txId=" + id));
    }
    @PostMapping("/preparar") public Map<String,Object> prepare(@RequestHeader HttpHeaders headers, @RequestBody Prepare body) {
        authenticate(headers);
        if (body.operacao() == null) throw new aula.iceibank.exception.BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "Missing operation");
        receive(body.txId(), body.vetorEnvio());
        var operation = new TwoPhaseRequest(body.txId(), body.operacao().tipo(),
                body.operacao().idConta(), body.operacao().valor(), body.coordenador());
        String vote = service.prepare(operation);
        return Map.of("txId", body.txId(), "voto", vote.equals("YES") ? "SIM" : "NAO",
                "motivo", vote.equals("YES") ? "" : service.refusalReason(operation), "vetorEnvio", service.sendReply(body.txId()));
    }
    @PostMapping("/decidir") public Map<String,Object> decide(@RequestHeader HttpHeaders headers, @RequestBody Decide body) {
        authenticate(headers); receive(body.txId(), body.vetorEnvio());
        if (body.operacao() != null) service.apply(new TwoPhaseRequest(body.txId(), body.operacao().tipo(),
                body.operacao().idConta(), body.operacao().valor(), body.coordenador()), body.decisao());
        else service.applyAll(body.txId(), body.decisao());
        return Map.of("txId", body.txId(), "decisao", body.decisao(), "vetorEnvio", service.sendReply(body.txId()));
    }
    @GetMapping("/status/{id}") public Map<String,Object> status(@RequestHeader HttpHeaders headers, @PathVariable UUID id) {
        authenticate(headers); return service.status(id);
    }
    @GetMapping("/transacoes") public List<Map<String,Object>> all(@RequestHeader HttpHeaders headers) {
        authenticate(headers); return service.all();
    }
    @PostMapping("/coordenar") public Map<String,Object> coordinate(@RequestHeader HttpHeaders headers, @RequestBody Coordinate body) {
        authenticate(headers);
        var status = bully.status();
        if (status.liderAtual() == null || status.liderAtual() != status.idAgencia())
            throw new aula.iceibank.exception.BusinessException(org.springframework.http.HttpStatus.CONFLICT, "Agency is not the current leader");
        return service.coordinate(new TransferRequest(body.sourceAccount(), body.destinationAccount(), body.amount()));
    }
}
