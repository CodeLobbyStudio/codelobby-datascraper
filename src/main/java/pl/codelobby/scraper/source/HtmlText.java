package pl.codelobby.scraper.source;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import java.util.ArrayList;
import java.util.Collections;

/** Readable HTML projection. The original DOM and source HTML are never modified. */
public final class HtmlText {
    private HtmlText() {}

    public static String fromHtml(String html) {
        return fromElement(Jsoup.parseBodyFragment(html).body());
    }

    public static String fromElement(Element source) {
        Element copy = new Element("div").appendChild(source.clone());
        copy.select("script, style").remove();
        // Inner expressions first: x<sup>2<sup>k</sup></sup> becomes x^(2^(k)).
        var scripts = new ArrayList<>(copy.select("sup, sub"));
        Collections.reverse(scripts);
        for (Element script : scripts) {
            String marker = script.normalName().equals("sup") ? "^(" : "_(";
            script.replaceWith(new TextNode(marker + script.wholeText().strip() + ")"));
        }
        for (Element lineBreak : copy.select("br")) lineBreak.replaceWith(new TextNode("\n"));
        for (Element element : copy.getAllElements()) {
            if (element.tag().isBlock()) {
                element.prependText("\n");
                element.appendText("\n");
            }
        }
        // Retain code indentation and literal spacing instead of collapsing all whitespace.
        return copy.wholeText().replace('\u00a0', ' ').strip();
    }
}
