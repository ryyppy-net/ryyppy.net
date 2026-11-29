package drinkcounter.posthog;

import com.posthog.server.PostHogInterface;
import org.springframework.stereotype.Component;

/**
 * Feature flags from PostHog, evaluated for a user by their id.
 */
@Component
public class FeatureFlags {

    private final PostHogInterface postHog;

    public FeatureFlags(PostHogInterface postHog) {
        this.postHog = postHog;
    }

    public boolean isEnabled(String key, int userId) {
        return postHog.evaluateFlags(Integer.toString(userId)).isEnabled(key);
    }
}
