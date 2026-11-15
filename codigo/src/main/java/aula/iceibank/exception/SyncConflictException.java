package aula.iceibank.exception;

import aula.iceibank.dto.SyncConflictResponse;

public class SyncConflictException extends RuntimeException {
    private final SyncConflictResponse response;

    public SyncConflictException(SyncConflictResponse response) {
        super(response.message());
        this.response = response;
    }

    public SyncConflictResponse response() {
        return response;
    }
}
