package aula.iceibank.service;

import aula.iceibank.dto.CreditEvent;
import aula.iceibank.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
public class CreditConsumer {
    private final TransferService transfers;
    private final ObjectMapper mapper;
    private final EventLogService logs;
    private final VectorClockService clock;
    private final AgencyTransactions agencyTransactions;

    public CreditConsumer(TransferService transfers, ObjectMapper mapper, EventLogService logs,
                          VectorClockService clock, AgencyTransactions agencyTransactions) {
        this.transfers = transfers; this.mapper = mapper; this.logs = logs; this.clock = clock;
        this.agencyTransactions = agencyTransactions;
    }
    @RabbitListener(queues = "fila-agencia-${bank.agency-id}", autoStartup = "${bank.messaging-enabled:true}")
    public void receive(Message message) {
        CreditEvent event = null;
        try {
            event = mapper.readValue(message.getBody(), CreditEvent.class);
            if (event == null) throw new IllegalArgumentException("Invalid credit payload");
            transfers.receiveCreditEvent(event);
        } catch (BusinessException | IllegalArgumentException | IOException exception) {
            // A missing destination is detected only after validating attribution and vector.
            // Its rejection is causally after the credit was sent, even though no credit committed.
            long[] received = event != null && exception instanceof BusinessException business
                    && business.getStatus() == HttpStatus.NOT_FOUND ? event.timestampVetorial() : null;
            agencyTransactions.execute(() -> logs.register("CREDIT_REJECTED",
                    received == null ? clock.localEvent() : clock.receiveEvent(received), exception.getMessage()));
            throw new AmqpRejectAndDontRequeueException("Invalid credit sent to DLQ", exception);
        }
    }
}
