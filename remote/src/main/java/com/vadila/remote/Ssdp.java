package com.vadila.remote;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text helpers for SSDP/UPnP discovery of smart TVs on the local network (pure Java, testable). */
public final class Ssdp {
    private Ssdp() {
    }

    public static final String GROUP = "239.255.255.250";
    public static final int PORT = 1900;
    public static final String[] TARGETS = {
            "ssdp:all",
            "urn:dial-multiscreen-org:service:dial:1",
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "roku:ecp"
    };

    public static String search(String target) {
        return "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: " + target + "\r\n\r\n";
    }

    /** value of a header in an SSDP response (case-insensitive), or null */
    public static String header(String response, String name) {
        if (response == null) return null;
        for (String line : response.split("\r?\n")) {
            int k = line.indexOf(':');
            if (k > 0 && line.substring(0, k).trim().equalsIgnoreCase(name)) return line.substring(k + 1).trim();
        }
        return null;
    }

    /** first <tag>value</tag> in a UPnP device description, unescaped; "" when absent */
    public static String tag(String xml, String tag) {
        if (xml == null) return "";
        Matcher m = Pattern.compile("<(?:[A-Za-z0-9_]+:)?" + tag + ">\\s*([^<]{1,160}?)\\s*</(?:[A-Za-z0-9_]+:)?" + tag + ">",
                Pattern.CASE_INSENSITIVE).matcher(xml);
        return m.find() ? unescape(m.group(1)) : "";
    }

    static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&#39;", "'").replace("&amp;", "&").trim();
    }

    /** true for addresses of the home network (10.x, 172.16-31.x, 192.168.x, link-local) */
    public static boolean isLocal(String host) {
        if (host == null) return false;
        String[] p = host.split("\\.");
        if (p.length != 4) return false;
        try {
            int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
            return a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168) || (a == 169 && b == 254);
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
