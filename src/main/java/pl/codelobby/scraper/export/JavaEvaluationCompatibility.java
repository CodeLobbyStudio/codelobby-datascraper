package pl.codelobby.scraper.export;

import org.jsoup.Jsoup;
import pl.codelobby.scraper.model.Problem;
import java.util.regex.Pattern;

/** Conservative checks for explicit evaluation rules absent from the return-value-only runner. */
final class JavaEvaluationCompatibility {
    private static final Pattern CUSTOM_JUDGE = Pattern.compile("\\bcustom\\s+judge\\s*:", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_ORDER = Pattern.compile(
            "\\b(?:return(?:ed)?|output|answer|results?)\\b[^.!?]{0,160}\\b(?:in any order|in either order|order does not matter)\\b",
            Pattern.CASE_INSENSITIVE);
    private JavaEvaluationCompatibility() {}
    static void validate(Problem problem) {
        String text = Jsoup.parse(problem.statementHtml()).text();
        if (CUSTOM_JUDGE.matcher(text).find())
            throw new IllegalArgumentException("Source requires a custom judge; this target checks only the returned value and cannot express additional judge assertions");
        if (ANY_ORDER.matcher(text).find())
            throw new IllegalArgumentException("Source explicitly permits alternative answer order; this target compares exact return values");
    }
}
