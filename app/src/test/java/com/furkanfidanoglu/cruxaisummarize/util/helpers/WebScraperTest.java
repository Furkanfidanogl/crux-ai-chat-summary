package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import okhttp3.*;
import static org.junit.Assert.*;

public class WebScraperTest {
    private static OkHttpClient fixture(Interceptor interceptor) {
        return new OkHttpClient.Builder().addInterceptor(interceptor).build();
    }
    private static Response.Builder page(Interceptor.Chain chain, String type, String text) {
        return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                .message("fixture").code(200).body(ResponseBody.create(text, MediaType.get(type)));
    }

    @Test public void localeAndSecrets() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr"));
            HttpUrl url = WebScraper.normalize(" HTTP://INFO.example/path?token=example#hidden ");
            assertEquals("https://info.example/", WebScraper.origin(url));
            assertNull(url.fragment());
            assertEquals("example", url.queryParameter("token"));
            for (String bad : new String[]{"ftp://example.com", "https://user:pass@example.com",
                    "https://localhost", "https://example.test:4433"}) {
                assertThrows(IllegalArgumentException.class, () -> WebScraper.normalize(bad));
            }
        } finally { Locale.setDefault(previous); }
    }

    @Test public void localAndReserved() throws Exception {
        for (String value : new String[]{"127.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.1.1",
                "192.168.1.1", "100.64.1.1", "169.254.1.1", "::1", "fd00::1", "fe80::1",
                "2001:db8::1", "224.0.0.1"}) {
            InetAddress ip = InetAddress.getByName(value);
            assertThrows(UnknownHostException.class, () -> WebScraper.checked(Collections.singletonList(ip)));
        }
        assertEquals(1, WebScraper.checked(Collections.singletonList(InetAddress.getByName("8.8.8.8"))).size());
    }

    @Test public void boundedRedirects() {
        AtomicInteger count = new AtomicInteger();
        OkHttpClient client = fixture(chain -> {
            count.incrementAndGet();
            return page(chain, "text/plain", "").code(302).header("Location", "/same").build();
        });
        WebScraper.Problem problem = assertThrows(WebScraper.Problem.class,
                () -> WebScraper.read(WebScraper.normalize("site.example/same"), client));
        assertEquals(WebScraper.Failure.REDIRECT, problem.kind);
        assertEquals(1, count.get());
    }

    @Test public void privateNoCacheAndFinalOrigin() throws Exception {
        AtomicInteger bytes = new AtomicInteger();
        AtomicInteger count = new AtomicInteger();
        String html = "<title>Site</title><article><h1>News</h1><p>Body</p><aside>Other</aside></article>";
        OkHttpClient client = fixture(chain -> {
            count.incrementAndGet();
            if (chain.request().url().host().equals("first.example"))
                return page(chain,"text/plain","").code(302).header("Location","https://last.example/?id=2").build();
            bytes.addAndGet(html.length());
            return page(chain,"text/html",html).build();
        });
        for (int i = 0; i < 2; i++) {
            WebScraper.Page result = WebScraper.read(WebScraper.normalize("first.example/?secret=1"), client);
            assertEquals("https://last.example/", result.origin);
            assertEquals("News Body", result.text);
        }
        assertEquals(4, count.get());
        assertEquals(2 * html.length(), bytes.get());
    }

    @Test public void oversizedHtmlUsesOnlyABoundedMarkedExcerpt() throws Exception {
        String html = "<title>Market</title><meta name=description content='Public charts'><script>"
                + new String(new char[WebScraper.LIMIT]).replace('\0', 'a') + "</script><p>Outside</p>";
        WebScraper.Page page = WebScraper.read(WebScraper.normalize("site.example"),
                fixture(chain -> page(chain, "text/html", html).build()));
        assertEquals("[Partial page excerpt]\nMarket\n\nPublic charts…", page.text);
    }

    @Test public void unsupportedEmptyAndOversize() {
        check("image/png", "file", WebScraper.Failure.TYPE);
        check("text/plain", " ", WebScraper.Failure.EMPTY);
        check("text/plain", new String(new char[1000001]), WebScraper.Failure.SIZE);
    }

    private void check(String mime, String data, WebScraper.Failure expected) {
        WebScraper.Problem error = assertThrows(WebScraper.Problem.class,
                () -> WebScraper.read(WebScraper.normalize("site.example"),
                        fixture(chain -> page(chain, mime, data).build())));
        assertEquals(expected, error.kind);
    }
    @Test public void scriptShellReadsOnlyPublicCopyFromSameSite() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String html = "<title>Portfolio</title><div id=root></div>"
                + "<script type=module src='https://cdn.example/bad.js'></script>"
                + "<script type=module src='/assets/index.js'></script>";
        String script = "const data=[{title:\"Project A\",summary:\"A long public description of the first Android application.\","
                + "password:\"SENSITIVE\"},{app:\"Project B\",summary:\"Another public description of a second application.\"}]";
        WebScraper.Page result = WebScraper.read(WebScraper.normalize("site.example/?token=private"), fixture(chain -> {
            calls.incrementAndGet();
            assertEquals("site.example", chain.request().url().host());
            if (chain.request().url().encodedPath().equals("/")) return page(chain, "text/html", html).build();
            assertNull(chain.request().url().query());
            return page(chain, "text/javascript", script).build();
        }));
        assertEquals(2, calls.get());
        assertTrue(result.text.contains("Project A") && result.text.contains("Project B"));
        assertFalse(result.text.contains("SENSITIVE") || result.text.contains("private"));
    }

    @Test public void articlesDoNotDropSiblingProjects() {
        String text = WebScraper.extract(org.jsoup.Jsoup.parse("<main><article>Project one</article><article>Project two</article></main>"));
        assertTrue(text.contains("one") && text.contains("two"));
    }

    @Test public void navigationDoesNotMaskStructuredArticle() throws Exception {
        String article = "A useful story about local art and small studios in the city.";
        String html = "<nav>" + String.join("", Collections.nCopies(60, "Menu ")) + "</nav>"
                + "<main></main><script type='application/ld+json'>{\"articleBody\":\"" + article + "\"}</script>";
        WebScraper.Page result = WebScraper.read(WebScraper.normalize("site.example"),
                fixture(chain -> page(chain, "text/html", html).build()));
        assertTrue(result.text.contains(article));
        assertFalse(result.text.contains("Menu"));
    }

    @Test public void longStructuredArticleGetsBoundedExcerpt() throws Exception {
        String article = String.join("", Collections.nCopies(500, "A small town newspaper. "));
        String html = "<script type='application/ld+json'>{\"articleBody\":\"" + article
                + "\",\"password\":\"PRIVATE\"}</script>";
        WebScraper.Page result = WebScraper.read(WebScraper.normalize("site.example"),
                fixture(chain -> page(chain, "text/html", html).build()));
        assertTrue(result.text.startsWith("[Partial page excerpt]"));
        assertTrue(result.text.contains("town newspaper"));
        assertTrue(result.text.length() <= 8000);
        assertFalse(result.text.contains("PRIVATE"));
    }
}
