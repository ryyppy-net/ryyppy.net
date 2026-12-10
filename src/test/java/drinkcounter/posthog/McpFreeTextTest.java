package drinkcounter.posthog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class McpFreeTextTest {

    @Test
    void urlUserInfoIsRedacted() {
        assertEquals("see https://[redacted]@example.com/x", McpFreeText.redact("see https://user:p4ss@example.com/x"));
    }

    @Test
    void urlSignatureAndCredentialQueryValuesAreRedacted() {
        assertEquals("https://h/p?a=1&sig=[redacted]&token=[redacted]&b=2",
                McpFreeText.redact("https://h/p?a=1&sig=abc123&token=xyz&b=2"));
        assertEquals("https://h/p#access_token=[redacted]", McpFreeText.redact("https://h/p#access_token=abc"));
        assertEquals("https://h/p?X-Amz-Signature=[redacted]", McpFreeText.redact("https://h/p?X-Amz-Signature=deadbeef"));
    }

    @Test
    void valueAfterCredentialKeyIsRedactedInEveryForm() {
        assertEquals("password=[redacted] next", McpFreeText.redact("password=hunter2 next"));
        assertEquals("Authorization: [redacted]", McpFreeText.redact("Authorization: Bearer abc.def.ghi"));
        assertEquals("{\"password\": [redacted]}", McpFreeText.redact("{\"password\": \"hunter2\"}"));
        assertEquals("client_secret: [redacted]", McpFreeText.redact("client_secret: s3cr3t"));
        assertEquals("apikey=[redacted]", McpFreeText.redact("apikey=abc"));
        assertEquals("x-api-key: [redacted]", McpFreeText.redact("x-api-key: abc"));
        assertEquals("Cookie: [redacted]", McpFreeText.redact("Cookie: JSESSIONID"));
    }

    @Test
    void textThatOnlyContainsACredentialWordIsKept() {
        assertEquals("the token was rejected", McpFreeText.redact("the token was rejected"));
        assertEquals("tokens=3", McpFreeText.redact("tokens=3"));
    }

    @Test
    void postHogTokensAreRedacted() {
        assertEquals("key [redacted] used", McpFreeText.redact("key phc_abcdefghijklmnopqrstuvwxyz0123 used"));
        assertEquals("phc_short", McpFreeText.redact("phc_short"));
    }

    @Test
    void emailsAreRedacted() {
        assertEquals("mail [redacted] now", McpFreeText.redact("mail first.last+tag@sub.example.com now"));
    }

    @Test
    void ipAddressesAreRedacted() {
        assertEquals("from [redacted]:8080", McpFreeText.redact("from 192.168.1.20:8080"));
        assertEquals("from [redacted]", McpFreeText.redact("from 2001:0db8:85a3:0000:0000:8a2e:0370:7334"));
        assertEquals("from [redacted]", McpFreeText.redact("from ::1"));
        assertEquals("from [redacted]", McpFreeText.redact("from fe80::1ff:fe23:4567:890a"));
    }

    @Test
    void timesAndVersionsAreNotTakenForAddresses() {
        assertEquals("at 12:30:45 on 1.2.3", McpFreeText.redact("at 12:30:45 on 1.2.3"));
    }

    @Test
    void cardNumbersThatPassLuhnAreRedacted() {
        assertEquals("card [redacted].", McpFreeText.redact("card 4111 1111 1111 1111."));
        assertEquals("card [redacted]", McpFreeText.redact("card 4111-1111-1111-1111"));
        assertEquals("id 1234567890123456", McpFreeText.redact("id 1234567890123456"));
    }

    @Test
    void socialSecurityNumbersAreRedacted() {
        assertEquals("ssn [redacted]", McpFreeText.redact("ssn 123-45-6789"));
    }

    @Test
    void phoneNumbersAreRedacted() {
        assertEquals("call [redacted]", McpFreeText.redact("call +358 40 123 4567"));
        assertEquals("call [redacted]", McpFreeText.redact("call (555) 123-4567"));
        assertEquals("call [redacted]", McpFreeText.redact("call 040 1234567"));
    }

    @Test
    void datesAndSmallNumbersAreNotTakenForPhoneNumbers() {
        assertEquals("on 2026-10-07 drink 42 of 1000", McpFreeText.redact("on 2026-10-07 drink 42 of 1000"));
    }

    @Test
    void textIsRedactedBeforeItIsCut() {
        String padding = "x".repeat(McpFreeText.MAX_LENGTH - 5);
        assertEquals(padding + " pass", McpFreeText.redactAndTruncate(padding + " password=hunter2hunter2"));
    }

    @Test
    void longTextIsCutToTheLimit() {
        assertEquals(McpFreeText.MAX_LENGTH, McpFreeText.redactAndTruncate("a".repeat(5000)).length());
    }

    @Test
    void cutNeverSplitsASurrogatePair() {
        String text = "a".repeat(McpFreeText.MAX_LENGTH - 1) + "😀";
        assertEquals(McpFreeText.MAX_LENGTH - 1, McpFreeText.redactAndTruncate(text).length());
    }

    @Test
    void truncateKeepsShortTextAndCutsLongTextToTheGivenLength() {
        assertEquals("abc", McpFreeText.truncate("abc", 256));
        assertEquals("a".repeat(256), McpFreeText.truncate("a".repeat(300), 256));
        assertEquals("a".repeat(255), McpFreeText.truncate("a".repeat(255) + "😀", 256));
    }
}
