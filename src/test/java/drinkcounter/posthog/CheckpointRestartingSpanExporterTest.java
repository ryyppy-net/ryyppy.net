package drinkcounter.posthog;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class CheckpointRestartingSpanExporterTest {

    private final AtomicInteger exports = new AtomicInteger();
    private HttpServer collector;
    private OtlpHttpSpanExporter otlpExporter;

    @BeforeEach
    public void startCollector() throws Exception {
        collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exports.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        collector.start();
        otlpExporter = OtlpHttpSpanExporter.builder()
                .setEndpoint("http://127.0.0.1:" + collector.getAddress().getPort() + "/v1/traces")
                .build();
    }

    @AfterEach
    public void stopCollector() {
        otlpExporter.shutdown().join(10, TimeUnit.SECONDS);
        collector.stop(0);
    }

    @Test
    public void exportsAgainAfterCheckpointAndRestore() {
        CheckpointRestartingSpanExporter exporter = new CheckpointRestartingSpanExporter(otlpExporter);
        exporter.start();
        assertThat(export(exporter).isSuccess()).isTrue();

        exporter.stop();
        assertThat(exporter.isRunning()).isFalse();
        assertThat(export(otlpExporter).isSuccess()).isFalse();

        exporter.start();
        assertThat(export(exporter).isSuccess()).isTrue();
        assertThat(exports).hasValue(2);
        exporter.shutdown().join(10, TimeUnit.SECONDS);
    }

    private static CompletableResultCode export(SpanExporter exporter) {
        return exporter.export(List.of(span())).join(10, TimeUnit.SECONDS);
    }

    private static SpanData span() {
        AtomicReference<SpanData> ended = new AtomicReference<>();
        SpanProcessor capture = new SpanProcessor() {
            @Override
            public void onStart(Context parentContext, ReadWriteSpan span) {
            }

            @Override
            public boolean isStartRequired() {
                return false;
            }

            @Override
            public void onEnd(ReadableSpan span) {
                ended.set(span.toSpanData());
            }

            @Override
            public boolean isEndRequired() {
                return true;
            }
        };
        try (SdkTracerProvider tracerProvider = SdkTracerProvider.builder().addSpanProcessor(capture).build()) {
            tracerProvider.get("test").spanBuilder("request").startSpan().end();
        }
        return ended.get();
    }
}
