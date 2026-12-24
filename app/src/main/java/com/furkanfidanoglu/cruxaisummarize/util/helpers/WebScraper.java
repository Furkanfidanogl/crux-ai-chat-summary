package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import com.furkanfidanoglu.cruxaisummarize.R;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import okhttp3.*;

public final class WebScraper {
    private WebScraper() {}
    static final int LIMIT = 1_000_000;
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(
            2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY).dns(host -> checked(Dns.SYSTEM.lookup(host)))
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .protocols(java.util.Collections.singletonList(Protocol.HTTP_1_1))
            .cookieJar(CookieJar.NO_COOKIES).cache(null).build();

    public enum Failure {
        ADDRESS(R.string.error_invalid_website), SIZE(R.string.web_size),
        TYPE(R.string.web_type), REDIRECT(R.string.web_redirect), EMPTY(R.string.web_empty),
        NETWORK(R.string.crux_chat_link_failed), BUSY(R.string.system_busy);
        public final int label;
        Failure(int id) { label = id; }
    }

    static final class Problem extends IOException {
        final Failure kind;
        Problem(Failure kind) { this.kind = kind; }
    }

    public static final class Page {
        public final String origin, text;
        Page(String origin, String text) { this.origin = origin; this.text = text; }
    }

    public interface ScrapeCallback {
        void onSuccess(Page page);
        void onError(Failure error);
    }

    // Only the origin is displayed or persisted. Query values are used for the requested GET only.
    public static String origin(HttpUrl url) {
        return url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString();
    }

    public static HttpUrl normalize(String input) {
        if (input == null || input.length() > 4096) throw new IllegalArgumentException();
        String value = input.trim();
        if (value.isEmpty() || value.indexOf('\\') >= 0 || value.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException();
        HttpUrl url = HttpUrl.get(value.contains("://") ? value : "https://" + value);
        if (!url.isHttps()) url = url.newBuilder().scheme("https").build();
        return validate(url);
    }

    private static HttpUrl validate(HttpUrl url) {
        if (url == null || !url.isHttps() || url.port() != 443 || url.toString().length() > 4096
                || !url.username().isEmpty() || !url.password().isEmpty()) throw new IllegalArgumentException();
        String host = url.host().toLowerCase(Locale.ROOT);
        if (!host.contains(".") || host.endsWith(".") || host.endsWith(".local")
                || host.endsWith(".localhost") || host.endsWith(".internal")) throw new IllegalArgumentException();
        return url.newBuilder().fragment(null).build();
    }

    static List<InetAddress> checked(List<InetAddress> addresses) throws UnknownHostException {
        if (addresses.isEmpty()) throw new UnknownHostException();
        for (InetAddress ip : addresses) {
            byte[] bytes = ip.getAddress();
            int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
            boolean reserved = bytes.length == 4
                    ? a == 0 || a >= 224 || (a == 100 && b >= 64 && b <= 127)
                    || (a == 192 && (b == 0 || b == 88 && c == 99))
                    || (a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                    || (a == 203 && b == 0 && c == 113)
                    : (a & 224) != 32 || (a == 32 && (b == 2 || b == 1 && (c <= 1 || c == 13 && bytes[3] == (byte)184)));
            if (reserved || ip.isLoopbackAddress() || ip.isLinkLocalAddress() || ip.isSiteLocalAddress()
                    || ip.isAnyLocalAddress() || ip.isMulticastAddress()) throw new UnknownHostException();
        }
        return addresses;
    }

    public static void scrapeUrl(String input, ScrapeCallback callback) {
        try {
            WORKERS.execute(() -> {
                try {
                    callback.onSuccess(read(normalize(input), CLIENT));
                } catch (Problem e) { callback.onError(e.kind); }
                catch (IllegalArgumentException e) { callback.onError(Failure.ADDRESS); }
                catch (IOException | RuntimeException e) { callback.onError(Failure.NETWORK); }
            });
        } catch (RejectedExecutionException busy) { callback.onError(Failure.BUSY); }
    }

    static Page read(HttpUrl target, Call.Factory client) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Set<HttpUrl> seen = new HashSet<>();
        for (int i = 0; i <= 5; i++) {
            if (!seen.add(target)) throw new Problem(Failure.REDIRECT);
            Call call = client.newCall(new Request.Builder().url(target)
                    .header("Accept", "text/html, application/xhtml+xml, text/plain").build());
            call.timeout().deadlineNanoTime(deadline);
            try (Response response = call.execute()) {
                if (response.isRedirect()) {
                    String next = response.header("Location");
                    if (next == null || next.length() > 4096) throw new Problem(Failure.REDIRECT);
                    target = validate(target.resolve(next));
                    continue;
                }
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null) throw new Problem(Failure.NETWORK);
                MediaType type = body.contentType();
                String mime = type == null ? "" : type.type() + "/" + type.subtype();
                if (!mime.equals("text/html") && !mime.equals("application/xhtml+xml")
                        && !mime.equals("text/plain")) throw new Problem(Failure.TYPE);
                boolean partial = body.contentLength() > LIMIT || body.source().request(LIMIT + 1L);
                String text;
                if ("text/plain".equals(mime)) {
                    if (partial) throw new Problem(Failure.SIZE);
                    text = body.string().trim();
                } else {
                    // Never buffer a large HTML response in full. The head can still contain
                    // useful metadata even when the rest is mostly scripts or dynamic data.
                    try (InputStream in = partial
                            ? new java.io.ByteArrayInputStream(body.source().readByteArray(LIMIT))
                            : body.byteStream()) {
                        Document doc = Jsoup.parse(in, type.charset() == null ? null : type.charset().name(), "");
                        // Count readable content only, retaining structured data until the fallback runs.
                        removePageChrome(doc);
                        if (!partial && doc.body().text().length() < 240) {
                            String copy = supplemental(doc, target, client, deadline);
                            text = extractCleaned(doc);
                            if (!copy.isEmpty()) {
                                text += "\n[Public page data; some entries may not be visible on screen]\n" + copy;
                            } else if (doc.body().text().isEmpty()) {
                                throw new Problem(Failure.EMPTY);
                            }
                        } else text = extractCleaned(doc);
                    }
                }
                if (text.isEmpty()) throw new Problem(Failure.EMPTY);
                if (partial || text.length() > 8000) {
                    String notice = "[Partial page excerpt]\n";
                    int end = Math.min(text.length(), 8000 - notice.length() - 1);
                    if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                    text = notice + text.substring(0, end) + "…";
                }
                return new Page(origin(target), text);
            }
        }
        throw new Problem(Failure.REDIRECT);
    }

    // A client-rendered shell may have no readable HTML. Read only public display
    // fields from its own bounded entry module. Never execute page code or follow
    // script redirects, import graphs, embedded links or API calls.
    private static final java.util.regex.Pattern COPY = java.util.regex.Pattern.compile(
            "(?:[,{]\\s*)\"?(title|app|headline|summary|description|intro|articleBody)\"?\\s*:\\s*\"([^\"\\\\\\r\\n]{3,1400})\"");

    static String publicCopy(String source) {
        java.util.regex.Matcher fields = COPY.matcher(source);
        Set<String> seen = new HashSet<>();
        StringBuilder out = new StringBuilder();
        int prose = 0;
        while (fields.find() && out.length() < 8000 && seen.size() < 80) {
            String value = fields.group(2).trim();
            if (value.contains("://") || value.contains("@") || value.contains("<")
                    || value.contains("{") || value.contains("=>") || !seen.add(value)) continue;
            if (value.length() >= 40 && value.contains(" ")) prose++;
            out.append(value).append('\n');
        }
        return prose == 0 ? "" : out.toString().trim();
    }

    // Only structured article bodies can exceed the short display-field limit.
    private static final java.util.regex.Pattern ARTICLE = java.util.regex.Pattern.compile(
            "\"articleBody\"\\s*:\\s*\"([^\"\\\\\\r\\n]{1401,8001}+)(?:\"|(?=[^\"\\\\\\r\\n]))");

    private static String supplemental(Document doc, HttpUrl base, Call.Factory client, long deadline) {
        for (Element data : doc.select("script[type=application/ld+json],script#__NEXT_DATA__")) {
            String source = data.data();
            java.util.regex.Matcher article = ARTICLE.matcher(source);
            if (article.find()) {
                String body = article.group(1);
                if (!body.contains("<") && !body.contains("{") && !body.contains("@")
                        && !body.contains("://") && !body.contains("=>")) return body;
            }
            String copy = publicCopy(source);
            if (!copy.isEmpty()) return copy;
        }
        for (Element script : doc.select("script[type=module][src],script[defer][src]")) {
            HttpUrl asset = base.resolve(script.attr("src"));
            if (asset == null || !asset.isHttps() || asset.port() != 443 || !asset.host().equals(base.host())
                    || !asset.username().isEmpty() || !asset.password().isEmpty() || asset.query() != null
                    || asset.toString().length() > 4096 || !asset.encodedPath().endsWith(".js")) continue;
            Call call = client.newCall(new Request.Builder().url(asset).build());
            call.timeout().deadlineNanoTime(Math.min(deadline, System.nanoTime() + TimeUnit.SECONDS.toNanos(4)));
            try (Response response = call.execute()) {
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null || body.contentType() == null
                        || !"javascript".equals(body.contentType().subtype())
                        || body.contentLength() > LIMIT || body.source().request(LIMIT + 1L)) return "";
                return publicCopy(body.string());
            } catch (IOException ignored) { return ""; }
        }
        return "";
    }

    private static void removePageChrome(Document doc) {
        doc.select("nav,footer,style,noscript,aside,.sidebar,.menu,.ad,.comments,.related,form,[hidden]").remove();
    }

    static String extract(Document doc) {
        removePageChrome(doc);
        return extractCleaned(doc);
    }

    private static String extractCleaned(Document doc) {
        doc.select("script").remove();
        Element best = null;
        int longest = 0;
        for (Element candidate : doc.select("article")) {
            int length = candidate.text().length();
            if (length > longest) { best = candidate; longest = length; }
        }
        Element main = doc.selectFirst("main");
        if (main != null && main.select("article").size() > 1) best = main;
        if (best == null) best = doc.selectFirst("main,#content,.entry-content,.post-body,.content");
        if (best == null) best = doc.body();
        Element heading = best.selectFirst("h1");
        String title = heading == null ? doc.title().trim() : heading.text();
        String text = best.text();
        if (text.length() < 800) {
            Element description = doc.selectFirst("meta[name=description],meta[property=og:description]");
            if (description != null) {
                String summary = description.attr("content").trim();
                if (!summary.isEmpty() && !text.contains(summary))
                    text = text.isEmpty() ? summary : summary + "\n" + text;
            }
        }
        return text.isEmpty() || text.startsWith(title) ? text : title + "\n\n" + text;
    }
}
