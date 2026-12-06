package aula.iceibank.cloud;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.sns.SnsClient;
import java.time.Instant;

@Service
@ConditionalOnProperty(name = "bank.cloud.enabled", havingValue = "true")
public class CloudOutboxDispatcher {
    private final CloudOutboxRepository entries;
    private final TransactionTemplate transactions;
    private final SnsClient sns;
    private final String topic;
    public CloudOutboxDispatcher(CloudOutboxRepository entries, TransactionTemplate transactions,
                                 SnsClient sns, @Value("${bank.cloud.topic-arn}") String topic) {
        this.entries = entries; this.transactions = transactions; this.sns = sns; this.topic = topic;
    }
    /** Only the agency's scheduler publishes; no network I/O occurs inside a bank transaction. */
    @Scheduled(fixedDelayString = "${bank.cloud.retry-interval-ms:2000}")
    public void dispatch() {
        for (CloudOutboxEntry entry : entries.findTop20ByPublishedAtIsNullAndNextAttemptLessThanEqualOrderByNextAttemptAsc(Instant.now())) {
            try {
                sns.publish(request -> request.topicArn(topic).message(entry.getPayload()));
                transactions.executeWithoutResult(status -> entries.findById(entry.getId()).ifPresent(saved -> {
                    saved.published(); entries.save(saved);
                }));
            } catch (RuntimeException exception) {
                // Never print SDK exceptions: endpoint URLs and credentials can be present in their text.
                transactions.executeWithoutResult(status -> entries.findById(entry.getId()).ifPresent(saved -> {
                    saved.retry(); entries.save(saved);
                }));
                LoggerFactory.getLogger(getClass()).warn("SNS delivery pending for decision {} (attempt {})", entry.getId(), entry.getAttempts() + 1);
            }
        }
    }
}
