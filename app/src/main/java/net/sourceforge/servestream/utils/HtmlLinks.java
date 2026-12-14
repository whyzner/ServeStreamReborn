package net.sourceforge.servestream.utils;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The links (a elements with an href) of a web page, made absolute against
 * the page address, with their text. This is all the app needed from jsoup:
 * newer jsoup versions need Java 8 library desugaring on Android 5-7 (they
 * failed to load there), and old ones have known vulnerabilities.
 * Comments, scripts and styles are skipped like an HTML parser would.
 */
public final class HtmlLinks {

    public static final class Link {
        public final String href;
        public final String text;

        Link(String href, String text) {
            this.href = href;
            this.text = text;
        }
    }

    private static final Pattern SKIP = Pattern.compile(
            "(?is)<!--.*?(?:-->|$)|<script\\b.*?(?:</script\\s*>|$)|<style\\b.*?(?:</style\\s*>|$)|<template\\b.*?(?:</template\\s*>|$)");
    /** An a start tag (attribute values may contain '>' inside quotes) and its content up to the end tag or the next link. */
    private static final Pattern ANCHOR = Pattern.compile(
            "(?is)<a((?:\\s+[^\\s=>/]+(?:\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+))?)*)\\s*/?>(.*?)(?=</a\\s*>|<a[\\s>/]|$)");
    private static final Pattern HREF = Pattern.compile(
            "(?is)(?:^|\\s)href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    /** Tags that separate words (like line or block breaks); other tags do not. */
    private static final Pattern BREAK_TAG = Pattern.compile("(?is)<(?:br|/?p|/?div|/?li|/?tr|/?td|/?th|/?h[1-6])\\b[^>]*>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z]+);?");

    private HtmlLinks() {
    }

    public static List<Link> find(String html, String baseUrl) {
        List<Link> links = new ArrayList<Link>();
        if (html == null) {
            return links;
        }
        String page = SKIP.matcher(html).replaceAll(" ");
        Matcher a = ANCHOR.matcher(page);
        while (a.find()) {
            Matcher h = HREF.matcher(a.group(1));
            if (!h.find()) {
                continue;
            }
            String raw = h.group(1) != null ? h.group(1) : h.group(2) != null ? h.group(2) : h.group(3);
            String inner = BREAK_TAG.matcher(a.group(2)).replaceAll(" ");
            String text = decode(TAG.matcher(inner).replaceAll("")).replaceAll("\\s+", " ").trim();
            links.add(new Link(resolve(baseUrl, decode(raw)), text));
        }
        return links;
    }

    /** Like jsoup's abs:href: the absolute address, or "" when it cannot be made one. */
    static String resolve(String base, String rel) {
        rel = rel.trim().replaceAll("[\\t\\n\\r]", "");
        try {
            URL b;
            try {
                b = new URL(base);
            } catch (MalformedURLException e) {
                return new URL(rel).toExternalForm();
            }
            if (rel.startsWith("?")) {
                // java.net.URL drops the base path for a query-only reference
                String path = b.getPath();
                rel = (path.length() == 0 ? "/" : path) + rel;
            }
            return new URL(b, rel).toExternalForm();
        } catch (MalformedURLException e) {
            return "";
        }
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String e = m.group(1);
            String r = null;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) {
                    r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                } else if (e.startsWith("#")) {
                    r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                }
            } catch (IllegalArgumentException ignored) {
                r = null;
            }
            if (r == null) {
                String n = e.toLowerCase(Locale.US);
                if (n.equals("amp")) r = "&";
                else if (n.equals("lt")) r = "<";
                else if (n.equals("gt")) r = ">";
                else if (n.equals("quot")) r = "\"";
                else if (n.equals("apos")) r = "'";
                else if (n.equals("nbsp")) r = "\u00a0";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(r != null ? r : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
