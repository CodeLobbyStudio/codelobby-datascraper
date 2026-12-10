package pl.codelobby.scraper.source;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.source.leetcode.LeetCodeSourceProvider;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SourceRegistryTest {
    private final SourceRegistry sources = SourceRegistry.discover();

    @Test void resolvesLeetCodeUrlsAndExplicitReferencesWithoutFetching() {
        for (String url : List.of("https://leetcode.com/problems/valid-parentheses/",
                "https://www.leetcode.com/problems/valid-parentheses/description/?envType=study-plan#example")) {
            var selection = sources.resolve(url, null);
            assertEquals("leetcode", selection.provider().id());
            assertEquals("valid-parentheses", selection.reference());
        }
        assertEquals("two-sum", sources.resolve("leetcode", "two-sum").reference());
    }

    @Test void rejectsUnsupportedOrAmbiguousSelectorsBeforeFetching() {
        for (String url : List.of("http://leetcode.com/problems/two-sum/", "https://other.invalid/problems/two-sum/",
                "https://leetcode.com/", "https://leetcode.com/problems/%2e%2e/", "https://user:password@leetcode.com/problems/two-sum/",
                "https://leetcode.com:444/problems/two-sum/"))
            assertThrows(IllegalArgumentException.class, () -> sources.resolve(url, null), url);
        assertThrows(IllegalArgumentException.class, () -> sources.resolve("leetcode", null));
        assertThrows(IllegalArgumentException.class, () -> sources.resolve("leetcode", "../task"));
        assertThrows(IllegalArgumentException.class, () -> sources.resolve("unknown", "task"));
        assertThrows(IllegalArgumentException.class, () -> sources.resolve("https://leetcode.com/problems/two-sum/", "two-sum"));
    }

    @Test void registryRejectsDuplicateProviders() {
        assertThrows(IllegalArgumentException.class, () -> new SourceRegistry(List.of(new LeetCodeSourceProvider(), new LeetCodeSourceProvider())));
    }
}
