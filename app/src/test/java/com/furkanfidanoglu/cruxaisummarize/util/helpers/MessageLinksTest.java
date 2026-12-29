package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import org.junit.Test;
import static org.junit.Assert.*;

public class MessageLinksTest {
    @Test public void ordinaryMessagesAndEmailsStayInChat() {
        for (String text : new String[] {"Anlat 1.oyuncu", ".trim()", "value.trim()", "str.compareTo(x)",
                "example.training", "dosya.network", "veri.csv", "ek.name@kitap.com.tr", "bir@alt.example.org"}) {
            assertFalse(text, MessageLinks.containsWebAddress(text));
        }
        assertFalse(MessageLinks.containsWebAddress(null));
    }

    @Test public void detectionKeepsDomainsSeparateFromEmailsAndLongerSuffixes() {
        for (String suffix : new String[]{"com", "net", "org", "edu", "gov", "io", "ai", "tr"}) {
            for (String prefix : new String[]{"shop", "kitap-2", "news.weekly"}) {
                String host = prefix + "." + suffix;
                assertTrue(host, MessageLinks.containsWebAddress("Bak (" + host + ")."));
                assertFalse(host, MessageLinks.containsWebAddress("mail@" + host));
                assertTrue(host, MessageLinks.containsWebAddress("mail@" + host + " • " + host));
                for (char c = 'a'; c <= 'z'; c++) {
                    assertFalse(host + c, MessageLinks.containsWebAddress(host + c));
                }
            }
        }
    }

    @Test public void linksRetainPathsAndDoNotSwallowSentencePunctuation() {
        for (String url : new String[]{"https://example.test/path", "HTTP://example.dev/about",
                "www.örnek.com", "shop.example.com.tr/products?id=2", "example.com/about"}) {
            var m = MessageLinks.WEB.matcher("Bak (" + url + ").");
            assertTrue(url, m.find());
            assertEquals(url, m.group());
        }
    }
}
