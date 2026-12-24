package in.safeconlifesciences.attendance;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Talks to the Apps Script web app: one POST, then GET on its redirect. */
final class Api {
    static String post(String address, String body) {
        try {
            URL url = new URL(address);
            byte[] data = body.getBytes("UTF-8");
            for (int hop = 0; hop < 6; hop++) {
                if (hop > 0 && !trusted(url)) return error("Server link is not set up correctly. Please tell your admin.");
                HttpURLConnection c = (HttpURLConnection) url.openConnection();
                boolean done = false;
                try {
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(330000);
                    c.setUseCaches(false);
                    if (hop == 0) {
                        c.setRequestMethod("POST");
                        c.setDoOutput(true);
                        c.setFixedLengthStreamingMode(data.length); // no silent re-send
                        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                        c.getOutputStream().write(data);
                    }
                    int code = c.getResponseCode();
                    String next = c.getHeaderField("Location");
                    if (code >= 300 && code < 400 && next != null) {
                        read(c.getInputStream()); // drained, so the connection is reused next time
                        url = new URL(url, next);
                        done = true;
                        continue;
                    }
                    if (code != 200) return offline("Server is not responding (" + code + "). Please try again.");
                    String text = read(c.getInputStream());
                    done = true;
                    return text.trim().startsWith("{") ? text : error("Server link is not set up correctly. Please tell your admin.");
                } finally {
                    if (!done) c.disconnect();
                }
            }
            return error("Server link is not set up correctly. Please tell your admin.");
        } catch (IOException e) {
            return offline("Could not connect. Check your internet and try again.");
        } catch (RuntimeException e) {
            return error("Something went wrong. Please try again.");
        }
    }

    static boolean trusted(URL u) {
        String h = u.getHost();
        return "https".equals(u.getProtocol()) && (h.equals("script.google.com") || h.endsWith(".googleusercontent.com"));
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    /** Temporary failure: no internet or the server did not answer. */
    static String offline(String message) {
        return "{\"ok\":false,\"offline\":true,\"error\":\"" + message + "\"}";
    }

    static String error(String message) {
        return "{\"ok\":false,\"error\":\"" + message + "\"}";
    }
}
