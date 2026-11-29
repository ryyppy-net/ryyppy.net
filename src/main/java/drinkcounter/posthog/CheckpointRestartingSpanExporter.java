package drinkcounter.posthog;

import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.context.SmartLifecycle;

/**
 * Sends spans through an OTLP exporter that is shut down before a CRaC checkpoint and rebuilt
 * from the same configuration after restore. The exporter's HTTP client keeps its connection to
 * PostHog open between exports, and a checkpoint fails on any open socket.
 */
class CheckpointRestartingSpanExporter implements SpanExporter, SmartLifecycle {

    private final Supplier<CompletableResultCode> flushQueuedSpans;
    private volatile OtlpHttpSpanExporter delegate;
    private volatile boolean delegateShutDown;
    private volatile boolean running;

    CheckpointRestartingSpanExporter(OtlpHttpSpanExporter delegate, Supplier<CompletableResultCode> flushQueuedSpans) {
        this.delegate = delegate;
        this.flushQueuedSpans = flushQueuedSpans;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        return delegate.export(spans);
    }

    @Override
    public CompletableResultCode flush() {
        return delegate.flush();
    }

    @Override
    public CompletableResultCode shutdown() {
        return delegate.shutdown();
    }

    @Override
    public void start() {
        if (delegateShutDown) {
            delegate = delegate.toBuilder().build();
            delegateShutDown = false;
        }
        running = true;
    }

    // Also runs on every context close, before the span processor is closed: send what it has queued first.
    @Override
    public void stop() {
        flushQueuedSpans.get().join(10, TimeUnit.SECONDS);
        delegate.shutdown().join(10, TimeUnit.SECONDS);
        delegateShutDown = true;
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // Stops after, and starts before, the beans whose work produces spans.
    @Override
    public int getPhase() {
        return Integer.MIN_VALUE;
    }
}
