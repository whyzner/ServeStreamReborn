package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;
import org.junit.Test;

/** The jsoup calls WebpageParser makes still behave the same after the 1.8.1 -> 1.16.2 upgrade. */
public class JsoupUsageUnitTest {

    @Test
    public void linksAreFoundAndMadeAbsolute() {
        String html = "<html><body><a href=\"song.mp3\">Song</a> <a href=\"/radio/live.pls\">Live &amp; loud</a>"
                + "<a href=\"https://other.example/x.m3u\">Other</a><a name=\"no-href\">none</a></body></html>";
        Document doc = Jsoup.parse(html);
        Elements links = doc.select("a[href]");
        assertEquals(3, links.size());
        links.get(0).setBaseUri("http://music.example/folder/");
        assertEquals("http://music.example/folder/song.mp3", links.get(0).attr("abs:href"));
        links.get(1).setBaseUri("http://music.example/folder/");
        assertEquals("http://music.example/radio/live.pls", links.get(1).attr("abs:href"));
        assertEquals("Live & loud", links.get(1).text());
        links.get(2).setBaseUri("http://music.example/folder/");
        assertEquals("https://other.example/x.m3u", links.get(2).attr("abs:href"));
    }
}
