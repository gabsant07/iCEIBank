package aula.iceibank.dto;

public record SyncConflictResponse(String message, long[] vetorConhecido, long[] vetorAtual,
                                   AccountResponse contaAtual) {}
