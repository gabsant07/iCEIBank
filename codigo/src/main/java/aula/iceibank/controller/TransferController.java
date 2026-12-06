package aula.iceibank.controller;

import aula.iceibank.dto.MessageResponse;
import aula.iceibank.dto.RemoteCreditRequest;
import aula.iceibank.dto.TransactionResponse;
import aula.iceibank.dto.TransferRequest;
import aula.iceibank.service.TransferService;
import aula.iceibank.service.TwoPhaseGateway;
import java.util.Map;
import aula.iceibank.security.InternalAgencySecurityService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {

    private final TransferService transferService;
    private final TwoPhaseGateway gateway;
    private final InternalAgencySecurityService internalAgencySecurityService;

    public TransferController(TransferService transferService,
                              InternalAgencySecurityService internalAgencySecurityService, TwoPhaseGateway gateway) {
        this.transferService = transferService;
        this.internalAgencySecurityService = internalAgencySecurityService;
        this.gateway = gateway;
    }

    @PostMapping
    public ResponseEntity<Map<String,Object>> transfer(@Valid @RequestBody TransferRequest request) {
        Map<String,Object> result = gateway.transfer(request);
        int status = "ABORT".equals(result.get("resultado")) ? 422
                : "PENDING".equals(result.get("resultado")) ? 202 : 200;
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping("/internal/credit")
    public ResponseEntity<MessageResponse> receiveCredit(
            @RequestHeader(value = "X-Agency-Key", required = false) String internalApiKey,
            @Valid @RequestBody RemoteCreditRequest request) {
        internalAgencySecurityService.validate(internalApiKey);
        return ResponseEntity.ok(transferService.receiveRemoteCredit(request));
    }
}
