package drinkcounter.posthog;

import com.posthog.server.PostHog;
import com.posthog.server.PostHogFeatureFlagEvaluations;
import com.posthog.server.PostHogInterface;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FeatureFlagsTest {

    @Test
    public void flagIsEvaluatedForTheUserId() {
        PostHog postHog = mock(PostHog.class);
        PostHogFeatureFlagEvaluations evaluations = mock(PostHogFeatureFlagEvaluations.class);
        when(postHog.evaluateFlags("42")).thenReturn(evaluations);
        when(evaluations.isEnabled("new-party-page")).thenReturn(true);

        assertTrue(new FeatureFlags(postHog).isEnabled("new-party-page", 42));
    }

    @Test
    public void everyFlagIsOffWithoutProjectToken() {
        PostHogInterface postHog = new PostHogConfiguration().postHog("", "");
        try {
            assertFalse(new FeatureFlags(postHog).isEnabled("new-party-page", 42));
        } finally {
            postHog.close();
        }
    }
}
