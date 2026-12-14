package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

/** Link lookup in web pages (what the station browser used jsoup for). */
public class HtmlLinksUnitTest {

    private static String hrefs(List<HtmlLinks.Link> links) {
        StringBuilder sb = new StringBuilder();
        for (HtmlLinks.Link l : links) {
            sb.append(l.href).append(" [").append(l.text).append("]\n");
        }
        return sb.toString();
    }

    @Test
    public void directoryListing() {
        String html = "<html><head><title>Index of /music</title></head><body><h1>Index of /music</h1><pre>"
                + "<a href=\"?C=N;O=D\">Name</a> <a href=\"/\">Parent Directory</a>"
                + "<a href=\"song%201.mp3\">song 1.mp3</a>   12-Dec-2026 10:00  4.1M"
                + "<a href='live.pls'>live.pls</a><a href=radio.m3u>radio.m3u</a></pre></body></html>";
        assertEquals("http://music.example/music/?C=N;O=D [Name]\n"
                + "http://music.example/ [Parent Directory]\n"
                + "http://music.example/music/song%201.mp3 [song 1.mp3]\n"
                + "http://music.example/music/live.pls [live.pls]\n"
                + "http://music.example/music/radio.m3u [radio.m3u]\n",
                hrefs(HtmlLinks.find(html, "http://music.example/music/")));
    }

    @Test
    public void textAttributesAndEntities() {
        String html = "<A HREF=\"x.mp3?a=1&amp;b=2\" title=\"a > b\"><img src=i.png> Rock &amp; <b>Roll</b>&#33;</A>"
                + "<a class=\"x\" href = \"https://other.example/y.m3u8\" >Other\n  station</a>";
        assertEquals("http://s.example/dir/x.mp3?a=1&b=2 [Rock & Roll!]\n"
                + "https://other.example/y.m3u8 [Other station]\n",
                hrefs(HtmlLinks.find(html, "http://s.example/dir/page.html")));
    }

    @Test
    public void ignoredPartsAndBrokenMarkup() {
        String html = "<!-- <a href=\"hidden.mp3\">x</a> --><script>var s='<a href=\"js.mp3\">';</script>"
                + "<style>a[href='css.mp3']{}</style><a name=\"top\">no href</a>"
                + "<a href=\"one.mp3\">one<a href=\"two.mp3\">two</a><a href=\"javascript:void(0)\">js</a>"
                + "<a href=\"../up.pls\">up";
        assertEquals("http://h.example/a/one.mp3 [one]\n"
                + "http://h.example/a/two.mp3 [two]\n"
                + " [js]\n"
                + "http://h.example/up.pls [up]\n",
                hrefs(HtmlLinks.find(html, "http://h.example/a/b")));
    }

    @Test
    public void nothingToFind() {
        assertEquals("", hrefs(HtmlLinks.find(null, "http://a/")));
        assertEquals("", hrefs(HtmlLinks.find("plain text, no links", "http://a/")));
    }
}
