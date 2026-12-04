/*
 * Clover - 4chan browser https://github.com/Floens/Clover/
 * Copyright (C) 2014  Floens
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.floens.chan.core.site.archive;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.CookieManager;

import org.floens.chan.utils.AndroidUtils;
import org.floens.chan.utils.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.HttpUrl;

/**
 * The hosts that serve the images of threads loaded from archives.
 * <p>
 * Several archives put Cloudflare's check in front of their image hosts, not only in front of
 * their API. Requests to these hosts send the same user agent and cookies as the in-app web view,
 * so once the user passes the check there, the app's own image requests get through too. When a
 * host answers with the check, listeners are told so the user can be asked to pass it.
 */
public class ArchiveMedia {
    private static final String TAG = "ArchiveMedia";

    // Host to the archive whose posts link to it
    private static final Map<String, Archive> hosts = new ConcurrentHashMap<>();
    // Host to a URL on it that answered with the check, until the check is passed
    private static final Map<String, String> checked = new ConcurrentHashMap<>();
    // Main thread only
    private static final List<Listener> listeners = new ArrayList<>();
    private static Handler handler;

    private ArchiveMedia() {
    }

    /**
     * Remembers that a file of a post from this archive is on this URL's host.
     */
    public static void register(Archive archive, HttpUrl url) {
        if (url == null || is4chan(url.host())) {
            // 4chan's own copy of the file, which needs nothing from the archive
            return;
        }
        hosts.put(url.host(), archive);
    }

    /**
     * The headers to send with a request to this URL. Empty unless it's on an archive's host.
     */
    public static Map<String, String> headers(String url) {
        String host = archiveHost(url);
        if (host == null) {
            return Collections.emptyMap();
        }
        Map<String, String> headers = new HashMap<>(2);
        headers.put("User-Agent", Archive.userAgent(AndroidUtils.getAppContext()));
        try {
            String cookies = CookieManager.getInstance().getCookie(url);
            if (!TextUtils.isEmpty(cookies)) {
                headers.put("Cookie", cookies);
            }
        } catch (Exception e) {
            // No WebView on this device, the request goes without cookies
            Logger.e(TAG, "Could not read cookies", e);
        }
        return headers;
    }

    /**
     * Looks at the answer to a request. If an archive's host answered with Cloudflare's check,
     * remembers it and tells the listeners. Can be called from any thread.
     *
     * @param cfMitigated the value of the cf-mitigated header, or null
     */
    public static void onResponse(String url, int code, String cfMitigated) {
        if ((code != 403 && code != 503) || cfMitigated == null) {
            return;
        }
        String host = archiveHost(url);
        if (host == null || url.contains("/_/api/")) {
            // The API's own check is handled by the thread loader
            return;
        }
        Archive archive = hosts.get(host);
        boolean isNew = checked.put(host, url) == null;
        Logger.i(TAG, archive.name + " asks for a check on " + host);
        if (isNew) {
            mainHandler().post(() -> {
                for (Listener listener : new ArrayList<>(listeners)) {
                    listener.onArchiveMediaCheck(archive, host, url);
                }
            });
        }
    }

    /**
     * The archive whose files are on this URL's host, or null.
     */
    public static Archive archiveFor(String url) {
        String host = archiveHost(url);
        return host == null ? null : hosts.get(host);
    }

    /**
     * If this URL's host answered with the check and it wasn't passed since.
     */
    public static boolean isChecked(String url) {
        String host = archiveHost(url);
        return host != null && checked.containsKey(host);
    }

    /**
     * An archive and a URL to pass its check on, if any of the archive's hosts asked for one.
     * Null otherwise.
     */
    public static Check pendingCheck(Archive archive) {
        for (Map.Entry<String, String> entry : checked.entrySet()) {
            if (hosts.get(entry.getKey()) == archive) {
                return new Check(archive, entry.getKey(), entry.getValue());
            }
        }
        return null;
    }

    /**
     * Called on the main thread once the check was passed on this host. Other hosts that got
     * the check's cookie with it, such as hosts of the same site, count as passed too.
     */
    public static void onCheckPassed(String host) {
        List<String> passed = new ArrayList<>();
        for (String checkedHost : new ArrayList<>(checked.keySet())) {
            if (checkedHost.equals(host) || hasClearance(checkedHost)) {
                checked.remove(checkedHost);
                passed.add(checkedHost);
            }
        }
        if (!passed.contains(host)) {
            passed.add(host);
        }
        for (String passedHost : passed) {
            for (Listener listener : new ArrayList<>(listeners)) {
                listener.onArchiveMediaCheckPassed(passedHost);
            }
        }
    }

    private static synchronized Handler mainHandler() {
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
        }
        return handler;
    }

    public static void addListener(Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /**
     * The host of the URL if it's an archive's image host, null otherwise.
     */
    public static String archiveHost(String url) {
        if (url == null || hosts.isEmpty()) {
            return null;
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null || !hosts.containsKey(parsed.host())) {
            return null;
        }
        return parsed.host();
    }

    private static boolean hasClearance(String host) {
        try {
            String cookies = CookieManager.getInstance().getCookie("https://" + host + "/");
            return cookies != null && cookies.contains("cf_clearance=");
        } catch (Exception e) {
            return false;
        }
    }

    static boolean is4chan(String host) {
        return host.equals("4cdn.org") || host.endsWith(".4cdn.org")
                || host.equals("4chan.org") || host.endsWith(".4chan.org")
                || host.equals("4channel.org") || host.endsWith(".4channel.org");
    }

    public static class Check {
        public final Archive archive;
        public final String host;
        public final String url;

        Check(Archive archive, String host, String url) {
            this.archive = archive;
            this.host = host;
            this.url = url;
        }
    }

    /**
     * Called on the main thread.
     */
    public interface Listener {
        default void onArchiveMediaCheck(Archive archive, String host, String url) {
        }

        default void onArchiveMediaCheckPassed(String host) {
        }
    }
}
