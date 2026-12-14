package net.sourceforge.servestream.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** JVM tests for the API-pointer and HLS detection (no device needed). */
public class StreamPointerUnitTest {

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toString("UTF-8");
    }

    private static InputStream stream(String s) throws IOException {
        return new ByteArrayInputStream(s.getBytes("UTF-8"));
    }

    @Test
    public void plainAddressReply() {
        String u = "https://radiolive.sbs.co.kr/powerfm/powerfm.stream/playlist.m3u8?token=abc&expires=1";
        assertEquals(u, StreamPointer.parse(u));
        assertEquals(u, StreamPointer.parse("  " + u + "\r\n"));
        assertEquals(u, StreamPointer.parse("﻿" + u));
    }

    @Test
    public void quotedJsonStringReply() {
        assertEquals("https://a.example/live/x.m3u8",
                StreamPointer.parse("\"https:\\/\\/a.example\\/live\\/x.m3u8\""));
    }

    @Test
    public void jsonReplyPrefersTheStreamAddress() {
        String body = "{\"home\":\"https://www.example.com/\",\"url\":\"https:\\/\\/cdn.example\\/live\\/playlist.m3u8?t=1\"}";
        assertEquals("https://cdn.example/live/playlist.m3u8?t=1", StreamPointer.parse(body));
        assertEquals("https://only.example/page", StreamPointer.parse("[\"https://only.example/page\"]"));
        assertNull(StreamPointer.parse("{\"status\":\"off air\"}"));
    }

    @Test
    public void playlistsPagesAndTextAreNotPointers() {
        assertNull(StreamPointer.parse(null));
        assertNull(StreamPointer.parse(""));
        assertNull(StreamPointer.parse("#EXTM3U\n#EXTINF:-1,Radio\nhttp://a/b\n"));
        assertNull(StreamPointer.parse("[playlist]\nFile1=http://a/b\nNumberOfEntries=1\n"));
        assertNull(StreamPointer.parse("<html><body>https://a/b</body></html>"));
        assertNull(StreamPointer.parse("hello world"));
        assertNull(StreamPointer.parse("https://a/b and more words"));
        StringBuilder big = new StringBuilder("https://a.example/");
        while (big.length() <= 16 * 1024) {
            big.append('x');
        }
        assertNull(StreamPointer.parse(big.toString()));
    }

    @Test
    public void pointerContentTypes() {
        assertTrue(StreamPointer.isPointerType("text/plain"));
        assertTrue(StreamPointer.isPointerType("text/html; charset=UTF-8"));
        assertTrue(StreamPointer.isPointerType("application/json;charset=utf-8"));
        assertTrue(StreamPointer.isPointerType("application/javascript"));
        assertFalse(StreamPointer.isPointerType(null));
        assertFalse(StreamPointer.isPointerType("audio/mpeg"));
        assertFalse(StreamPointer.isPointerType("audio/x-mpegurl"));
        assertFalse(StreamPointer.isPointerType("application/vnd.apple.mpegurl"));
        assertFalse(StreamPointer.isPointerType("audio/x-scpls"));
        assertFalse(StreamPointer.isPointerType("video/mp2t"));
    }

    @Test
    public void hlsIsPlayedAsOneStreamAndTheReplyIsKept() throws IOException {
        String hls = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nseg1.aac\n";
        StreamPointer.Peek p = StreamPointer.peek("application/vnd.apple.mpegurl", stream(hls));
        assertTrue(p.playAsOne());
        assertNull(p.target);
        assertEquals(hls, readAll(p.rest));
    }

    @Test
    public void ordinaryM3uStaysAPlaylist() throws IOException {
        String m3u = "#EXTM3U\n#EXTINF:-1,Radio\nhttp://a.example/stream\n";
        StreamPointer.Peek p = StreamPointer.peek("audio/x-mpegurl", stream(m3u));
        assertFalse(p.playAsOne());
        assertEquals(m3u, readAll(p.rest));
    }

    @Test
    public void apiReplyGivesTheTarget() throws IOException {
        StreamPointer.Peek p = StreamPointer.peek("text/plain", stream("https://x.example/y.m3u8?token=1\n"));
        assertTrue(p.playAsOne());
        assertEquals("https://x.example/y.m3u8?token=1", p.target);
    }

    @Test
    public void audioIsLeftUntouched() throws IOException {
        InputStream in = stream("ID3....");
        StreamPointer.Peek p = StreamPointer.peek("audio/mpeg", in);
        assertSame(in, p.rest);
        assertFalse(p.playAsOne());
    }

    @Test
    public void longTextReplyIsKeptWhole() throws IOException {
        StringBuilder big = new StringBuilder();
        while (big.length() < 40 * 1024) {
            big.append("line of text ").append(big.length()).append('\n');
        }
        StreamPointer.Peek p = StreamPointer.peek("text/plain", stream(big.toString()));
        assertNull(p.target);
        assertEquals(big.toString(), readAll(p.rest));
    }
}
