package pl.codelobby.scraper.source.leetcode;

import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.source.ProblemSourceProvider;
import java.net.URI;
import java.time.Clock;
import java.util.regex.Pattern;

public final class LeetCodeSourceProvider implements ProblemSourceProvider {
    private static final Pattern PATH = Pattern.compile("/problems/([a-z0-9]+(?:-[a-z0-9]+)*)(?:/description)?/?");
    @Override public String id() { return "leetcode"; }
    @Override public boolean supports(URI url) {
        return "https".equalsIgnoreCase(url.getScheme()) && url.getUserInfo() == null && url.getPort() == -1
                && ("leetcode.com".equalsIgnoreCase(url.getHost()) || "www.leetcode.com".equalsIgnoreCase(url.getHost()));
    }
    @Override public String resolveReference(String reference) {
        if (!reference.contains("://")) { LeetCodeSource.validateSlug(reference); return reference; }
        URI url = URI.create(reference);
        if (!supports(url)) throw new IllegalArgumentException("Expected an HTTPS LeetCode problem URL");
        var matcher = PATH.matcher(url.getRawPath());
        if (!matcher.matches()) throw new IllegalArgumentException("Expected /problems/<slug>/ or /problems/<slug>/description/");
        String slug = matcher.group(1); LeetCodeSource.validateSlug(slug); return slug;
    }
    @Override public Adapter configure(JsonTransport transport, JsonFiles json, Clock clock) {
        return new Adapter(new LeetCodeSource(transport, json), new LeetCodeNormalizer(json, clock));
    }
}
