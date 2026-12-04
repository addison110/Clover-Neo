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
package org.floens.chan.ui.controller;

import android.annotation.SuppressLint;
import android.content.Context;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.floens.chan.controller.Controller;
import org.floens.chan.core.site.archive.Archive;
import org.floens.chan.core.site.archive.ArchiveMedia;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * Opens a file on an archive's image host that answered with Cloudflare's check, so the user can
 * pass it. Once the page shows the file instead of the check, the view closes, and the app's
 * image requests to that host send the cookie the check left.
 */
public class ArchiveMediaCheckController extends Controller {
    private final ArchiveMedia.Check check;

    private WebView webView;
    private boolean passed;

    public ArchiveMediaCheckController(Context context, ArchiveMedia.Check check) {
        super(context);
        this.check = check;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    public void onCreate() {
        super.onCreate();
        navigation.title = check.archive.name;

        webView = new WebView(context);
        CookieManager.getInstance().setAcceptCookie(true);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        // The cookie only works with the user agent that got it, so the app's own requests to the
        // archive use the same default user agent
        settings.setUserAgentString(Archive.userAgent(context));
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (passed) {
                    return;
                }
                // The check page is HTML, the file is an image or a video
                view.evaluateJavascript("document.contentType", result -> {
                    String type = unquote(result);
                    if (!passed && (type.startsWith("image/") || type.startsWith("video/"))) {
                        passed = true;
                        CookieManager.getInstance().flush();
                        navigationController.popController();
                        ArchiveMedia.onCheckPassed(check.host);
                    }
                });
            }
        });
        webView.loadUrl(check.url);
        view = webView;
    }

    // evaluateJavascript gives the result as a JSON string literal
    private static String unquote(String result) {
        try {
            return new JSONArray("[" + result + "]").optString(0, "");
        } catch (JSONException e) {
            return "";
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        webView.stopLoading();
        webView.destroy();
    }
}
