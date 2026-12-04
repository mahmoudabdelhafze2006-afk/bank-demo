package com.example.bankdemo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * Closes the database cleanly before the JVM stops.
 *
 * <p>For MySQL this is a no-op beyond an orderly pool shutdown. For the embedded H2 file profile it
 * is essential: {@code SHUTDOWN} flushes the write-ahead log, drops the file lock and removes the
 * {@code .lock.db} file, so the next process opens the database with every committed transaction
 * already on disk. Without it a kill -TERM could leave the lock behind and the next start would
 * either refuse to open the file or recover it.</p>
 *
 * <p>Only a shutdown happens here - no data is written, moved or deleted.</p>
 */
@Component
public class DatabaseShutdown implements ApplicationListener<ContextClosedEvent> {
    private static final Logger log = LoggerFactory.getLogger(DatabaseShutdown.class);

    private final DataSource dataSource;

    public DatabaseShutdown(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        try (Connection c = dataSource.getConnection()) {
            String product = c.getMetaData().getDatabaseProductName();
            if (!product.toUpperCase().contains("H2")) {
                log.info("[db-shutdown] {} connection closed", product);
                return;
            }
            try (Statement st = c.createStatement()) {
                st.execute("SHUTDOWN");
                log.info("[db-shutdown] H2 database flushed and unlocked");
            }
        } catch (Exception e) {
            log.warn("[db-shutdown] could not close the database cleanly: {}", e.toString());
        }
    }
}
