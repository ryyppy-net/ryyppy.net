package drinkcounter.posthog;

import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Traces go to PostHog only under the production profile, which configures the OTLP endpoint. */
@Configuration(proxyBeanMethods = false)
@Profile("production")
class TraceExportConfiguration {

    @Bean
    CheckpointRestartingSpanExporter checkpointRestartingSpanExporter(OtlpHttpSpanExporter otlpHttpSpanExporter,
            ObjectProvider<SdkTracerProvider> tracerProvider) {
        return new CheckpointRestartingSpanExporter(otlpHttpSpanExporter,
                () -> tracerProvider.getObject().forceFlush());
    }

    // Boot's default lists every SpanExporter bean, which would export each span through the raw exporter too.
    @Bean
    SpanExporters spanExporters(CheckpointRestartingSpanExporter exporter) {
        return SpanExporters.of(exporter);
    }
}
