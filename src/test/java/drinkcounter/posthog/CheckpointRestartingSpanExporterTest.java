package drinkcounter.posthog;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class CheckpointRestartingSpanExporterTest {

    private final AtomicInteger exports = new AtomicInteger();
    private HttpServer collector;
    private CheckpointRestartingSpanExporter exporter;
    private SdkTracerProvider tracerProvider;

    @BeforeEach
    public void start() throws Exception {
        collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exports.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        collector.start();
        OtlpHttpSpanExporter otlpExporter = OtlpHttpSpanExporter.builder()
                .setEndpoint("http://127.0.0.1:" + collector.getAddress().getPort() + "/v1/traces")
                .build();
        exporter = new CheckpointRestartingSpanExporter(otlpExporter, () -> tracerProvider.forceFlush());
        tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).setScheduleDelay(Duration.ofHours(1)).build())
                .build();
        exporter.start();
    }

    @AfterEach
    public void stop() {
        tracerProvider.shutdown().join(10, TimeUnit.SECONDS);
        collector.stop(0);
    }

    @Test
    public void sendsQueuedSpansBeforeCheckpoint() {
        endSpan();

        exporter.stop();

        assertThat(exporter.isRunning()).isFalse();
        assertThat(exports).hasValue(1);
    }

    @Test
    public void exportsAgainAfterRestore() {
        exporter.stop();
        exporter.start();

        endSpan();
        tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);

        assertThat(exports).hasValue(1);
    }

    private void endSpan() {
        tracerProvider.get("test").spanBuilder("request").startSpan().end();
    }
}
