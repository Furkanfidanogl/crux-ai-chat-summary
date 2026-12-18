package com.furkanfidanoglu.cruxaisummarize.fragment;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class CruxWebTest {
    @Test public void routesAreDistinctAndUseOnlySupportedLanguages() {
        for (String lang : new String[]{"en", "tr", "fr", "", "../"}) {
            String base = "https://cruxai.netlify.app/" + ("tr".equals(lang) ? "tr" : "en");
            assertEquals(base + "/terms/", CruxWeb.TERMS.url(lang));
            assertEquals(base + "/privacy/", CruxWeb.PRIVACY.url(lang));
            assertEquals(base + "/support/", CruxWeb.SUPPORT.url(lang));
        }
    }
}
