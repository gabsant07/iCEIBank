package aula.iceibank.cloud;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import java.net.URI;
import java.time.Duration;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "bank.cloud.enabled", havingValue = "true")
public class CloudConfig {
    @Bean(destroyMethod = "close")
    SnsClient cloudSnsClient(@Value("${bank.cloud.region:us-east-1}") String region,
                             @Value("${bank.cloud.endpoint:}") String endpoint) {
        var builder = SnsClient.builder().region(Region.of(region))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(2)).socketTimeout(Duration.ofSeconds(5)))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(8)));
        if (!endpoint.isBlank()) builder.endpointOverride(URI.create(endpoint));
        return builder.build();
    }
}
