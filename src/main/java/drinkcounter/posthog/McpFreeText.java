package drinkcounter.posthog;

import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strips credentials and personal data from free text before it is sent to PostHog, following
 * PostHog's MCP Analytics redaction rules.
 */
final class McpFreeText {

    static final int MAX_LENGTH = 2048;

    private static final String REDACTED = "[redacted]";

    private static final String SEPARATOR = "[ _-]?";
    private static final String CREDENTIAL_KEY = "(?:authorization|cookie|set-cookie|x-api-key|token|password|secret"
            + "|api" + SEPARATOR + "key|api" + SEPARATOR + "token|access" + SEPARATOR + "token"
            + "|refresh" + SEPARATOR + "token|client" + SEPARATOR + "secret|private" + SEPARATOR + "key)";
    private static final String VALUE = "(?:\"[^\"]*\"|'[^']*'|(?:Bearer|Basic|Token)\\s+[^\\s,;&\"']+|[^\\s,;&\"']+)";

    private static final Pattern URL_USER_INFO = Pattern.compile("([a-z][a-z0-9+.-]*://)[^\\s/@]+@", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL_SIGNATURE = Pattern.compile(
            "([?&#;](?:sig|signature|x-amz-signature)=)[^&#\\s]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern CREDENTIAL = Pattern.compile(
            "(?<![A-Za-z0-9])([\"']?" + CREDENTIAL_KEY + "[\"']?\\s*[:=]\\s*)" + VALUE, Pattern.CASE_INSENSITIVE);
    private static final Pattern POSTHOG_TOKEN = Pattern.compile("(?<![A-Za-z0-9])ph[a-z]_[A-Za-z0-9_-]{20,}");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}");
    private static final Pattern CARD = Pattern.compile("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");
    private static final Pattern SSN = Pattern.compile("(?<!\\d)\\d{3}-\\d{2}-\\d{4}(?!\\d)");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])");
    private static final Pattern IPV6 = Pattern.compile(
            "(?<![\\w:])(?:(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}|[0-9A-Fa-f:]*::[0-9A-Fa-f:]*)(?![\\w:])");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![\\w+])(?:\\+\\d[\\d ().-]{6,}\\d|\\(?\\d{3}\\)?[ .-]\\d{3}[ .-]\\d{4}|0\\d{1,2}[ -]?\\d{6,8})(?![\\w])");

    private McpFreeText() {
    }

    /** Redacts first, then cuts to {@link #MAX_LENGTH}, so a cut never leaves half a secret. */
    static String redactAndTruncate(String text) {
        return truncate(redact(text), MAX_LENGTH);
    }

    /** Cuts to at most {@code maxLength} chars without splitting a surrogate pair. */
    static String truncate(String text, int maxLength) {
        if (text.length() <= maxLength) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return text.substring(0, end);
    }

    static String redact(String text) {
        String result = URL_USER_INFO.matcher(text).replaceAll("$1" + REDACTED + "@");
        result = URL_SIGNATURE.matcher(result).replaceAll("$1" + REDACTED);
        result = CREDENTIAL.matcher(result).replaceAll("$1" + REDACTED);
        result = POSTHOG_TOKEN.matcher(result).replaceAll(REDACTED);
        result = EMAIL.matcher(result).replaceAll(REDACTED);
        result = CARD.matcher(result).replaceAll(McpFreeText::cardOrUnchanged);
        result = SSN.matcher(result).replaceAll(REDACTED);
        result = IPV4.matcher(result).replaceAll(REDACTED);
        result = IPV6.matcher(result).replaceAll(REDACTED);
        return PHONE.matcher(result).replaceAll(REDACTED);
    }

    private static String cardOrUnchanged(MatchResult match) {
        return passesLuhn(match.group()) ? REDACTED : Matcher.quoteReplacement(match.group());
    }

    private static boolean passesLuhn(String digitsWithSeparators) {
        int sum = 0;
        boolean doubled = false;
        for (int i = digitsWithSeparators.length() - 1; i >= 0; i--) {
            char c = digitsWithSeparators.charAt(i);
            if (!Character.isDigit(c)) {
                continue;
            }
            int digit = c - '0';
            if (doubled) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            doubled = !doubled;
        }
        return sum % 10 == 0;
    }
}
