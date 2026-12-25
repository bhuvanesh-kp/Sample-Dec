package com.system.distributed.common.nats;

import java.io.IOException;

import com.system.distributed.common.config.CommonAutoConfiguration;
import com.system.distributed.common.config.CommonProperties;
import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.ErrorListener;
import io.nats.client.Nats;
import io.nats.client.Options;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Shared NATS connection for services that ship {@code jnats} (scheduler, worker).
 * <p>
 * Connection liveness is observed via the Compose NATS healthcheck for now (and Grafana
 * metrics later); no Spring health indicator is registered on purpose. JetStream
 * stream/consumer provisioning belongs to Phase 2.
 */
@AutoConfiguration(after = CommonAutoConfiguration.class)
@ConditionalOnClass(name = "io.nats.client.Connection")
public class NatsAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NatsAutoConfiguration.class);

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    Connection natsConnection(CommonProperties properties,
            @Value("${spring.application.name:service}") String applicationName)
            throws IOException, InterruptedException {
        String url = properties.getNats().getUrl();
        Options options = Options.builder()
                .server(url)
                .connectionName(applicationName + "-" + properties.getEffectiveInstanceId())
                .maxReconnects(-1)
                .connectionListener(loggingConnectionListener())
                .errorListener(new ErrorListener() {
                    @Override
                    public void errorOccurred(Connection conn, String error) {
                        log.warn("NATS error: {}", error);
                    }

                    @Override
                    public void exceptionOccurred(Connection conn, Exception exp) {
                        log.warn("NATS exception: {}", exp.toString());
                    }
                })
                .build();

        log.info("Connecting to NATS at {}", url);
        // Returns immediately if the server is unreachable and keeps retrying in the background,
        // so a slow NATS start does not crash the service.
        return Nats.connectReconnectOnConnect(options);
    }

    private static ConnectionListener loggingConnectionListener() {
        return (conn, event) -> {
            switch (event) {
                case CONNECTED, RECONNECTED, RESUBSCRIBED ->
                        log.info("NATS {} ({})", event, conn.getConnectedUrl());
                case DISCONNECTED, CLOSED -> log.warn("NATS {}", event);
                default -> log.debug("NATS {}", event);
            }
        };
    }
}
