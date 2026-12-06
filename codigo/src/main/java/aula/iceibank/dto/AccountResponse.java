package aula.iceibank.dto;

import aula.iceibank.entity.Account;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountResponse(
        Long accountNumber,
        String holderName,
        BigDecimal balance,
        Integer agencyId,
        Instant createdAt,
        long[] vetorAtual,
        BigDecimal reserved,
        BigDecimal availableBalance
) {
    public static AccountResponse from(Account account) {
        return from(account, null);
    }

    public static AccountResponse from(Account account, long[] vector) {
        return new AccountResponse(account.getAccountNumber(), account.getHolderName(), account.getBalance(),
                account.getAgencyId(), account.getCreatedAt(), vector == null ? null : vector.clone(),
                account.getReserved(), account.getAvailableBalance());
    }
}
