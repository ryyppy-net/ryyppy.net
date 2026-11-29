package drinkcounter.posthog;

import com.posthog.server.PostHog;
import com.posthog.server.PostHogConfig;
import com.posthog.server.PostHogInterface;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The PostHog client behind error tracking and feature flags. With no project token the client
 * stays disabled: nothing is sent and every flag reads as off. Inject {@link PostHogInterface}
 * and call {@code evaluateFlags(userId).isEnabled(key)} to read a flag.
 */
@Configuration(proxyBeanMethods = false)
public class PostHogConfiguration {

    @Bean(destroyMethod = "close")
    public PostHogInterface postHog(
            @Value("${posthog.project-token:}") String projectToken,
            @Value("${posthog.host:}") String host) {
        return PostHog.with(PostHogConfig.builder(projectToken).host(host).build());
    }
}
