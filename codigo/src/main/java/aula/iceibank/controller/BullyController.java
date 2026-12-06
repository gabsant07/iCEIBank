package aula.iceibank.controller;

import aula.iceibank.config.BankProperties;
import aula.iceibank.exception.BusinessException;
import aula.iceibank.security.InternalAgencySecurityService;
import aula.iceibank.service.BullyService;
import aula.iceibank.service.VectorClockService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/bully")
public class BullyController {
    public record Election(@NotNull Integer origemId, @NotNull long[] vetorEnvio) {}
    public record Coordinator(@NotNull Integer liderId, @NotNull long[] vetorEnvio) {}

    private final BullyService bully;
    private final BankProperties properties;
    private final InternalAgencySecurityService security;

    public BullyController(BullyService bully, BankProperties properties, InternalAgencySecurityService security) {
        this.bully = bully;
        this.properties = properties;
        this.security = security;
    }

    @GetMapping("/lider")
    public BullyService.Status leader() {
        return bully.status();
    }

    @PostMapping("/eleicao")
    public void election(@RequestHeader org.springframework.http.HttpHeaders headers,
                         @Valid @RequestBody Election request) {
        authenticate(headers);
        validate(request.origemId(), request.vetorEnvio());
        if (request.origemId() >= properties.getAgencyId()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Election sender must have a smaller ID");
        }
        bully.receiveElection(request.origemId(), request.vetorEnvio());
    }

    @PostMapping("/coordenador")
    public void coordinator(@RequestHeader org.springframework.http.HttpHeaders headers,
                            @Valid @RequestBody Coordinator request) {
        authenticate(headers);
        validate(request.liderId(), request.vetorEnvio());
        bully.receiveCoordinator(request.liderId(), request.vetorEnvio());
    }

    private void authenticate(org.springframework.http.HttpHeaders headers) {
        String key = headers.getFirst("x-token-interno");
        security.validate(key == null ? headers.getFirst("X-Agency-Key") : key);
    }

    private void validate(int peer, long[] vector) {
        if (!properties.getAgencies().containsKey(peer) || peer == properties.getAgencyId()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Unknown or local agency");
        }
        try {
            VectorClockService.validate(vector);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }
}
