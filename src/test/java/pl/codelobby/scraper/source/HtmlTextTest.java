package pl.codelobby.scraper.source;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HtmlTextTest {
    @Test void retainsPowersIndicesAndNestedExpressions() {
        assertEquals("10^(4), 2^(-31), a_(i+1), x^(2^(k))", HtmlText.fromHtml(
                "10<sup>4</sup>, 2<sup>-31</sup>, a<sub>i+1</sub>, x<sup>2<sup>k</sup></sup>"));
    }

    @Test void separatesBlocksListItemsAndExplicitLineBreaks() {
        String text = HtmlText.fromHtml("<p>First</p><p>Second<br>Third</p><ul><li>Fourth</li><li>Fifth</li></ul>");
        assertTrue(text.matches("(?s)First\\n+Second\\nThird\\n+Fourth\\n+Fifth"));
    }

    @Test void retainsCodeWhitespaceAndDecodesEntities() {
        String code = "if x < 10:\n    print(\"  spaced  \")";
        assertEquals(code, HtmlText.fromHtml("<pre>if x &lt; 10:\n    print(&quot;  spaced  &quot;)</pre>"));
    }

    @Test void doesNotMutateSourceAndOmitsNonVisibleScripts() {
        var source = Jsoup.parseBodyFragment("<p>10<sup>4</sup></p><script>hidden</script><style>hidden</style>").body();
        String before = source.html();
        assertEquals("10^(4)", HtmlText.fromElement(source));
        assertEquals(before, source.html());
    }
}
