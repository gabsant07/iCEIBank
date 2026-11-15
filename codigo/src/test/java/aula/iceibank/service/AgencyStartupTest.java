package aula.iceibank.service;

import aula.iceibank.IceiBankApplication;
import aula.iceibank.repository.AccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgencyStartupTest {
    @TempDir Path work;

    @Test
    void restoresDurableVectorBeforeOpeningTheAgencyPort() {
        String[] args = {
                "--server.port=0",
                "--bank.event-directory=" + work.resolve("logs"),
                "--spring.datasource.url=jdbc:h2:file:" + work.resolve("agency") + ";WRITE_DELAY=0",
                "--spring.jpa.hibernate.ddl-auto=update",
                "--bank.messaging-enabled=false",
                "--bank.bully.enabled=false"
        };
        long[] stored;
        try (var first = new SpringApplication(IceiBankApplication.class).run(args)) {
            var clock = first.getBean(VectorClockService.class);
            var logs = first.getBean(EventLogService.class);
            stored = first.getBean(AgencyTransactions.class).execute(() -> {
                long[] vector = clock.receiveEvent(new long[]{1, 9, 2});
                logs.register("PERSISTED_VECTOR", vector, "Previous process");
                return vector;
            });
        }

        AtomicReference<long[]> clockAtOpen = new AtomicReference<>();
        SpringApplication restarted = new SpringApplication(IceiBankApplication.class);
        restarted.addListeners((ApplicationListener<WebServerInitializedEvent>) event -> {
            var context = event.getApplicationContext();
            clockAtOpen.set(context.getBean(VectorClockService.class).current());
            assertTrue(context.getBean(AccountRepository.class).existsById(3L));
        });
        try (var second = restarted.run(args)) {
            assertArrayEquals(stored, clockAtOpen.get());
            assertArrayEquals(stored, second.getBean(VectorClockService.class).current());
        }
    }
}
