package com.sudhakaran.skvision;

import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

public class MainActivity extends BridgeActivity {
    private DhivaAR ar;

    @Override
    public void onPause() {
        if (ar != null) ar.onPause();
        super.onPause();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (ar != null) ar.onResume();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ar = new DhivaAR(this, bridge.getWebView());
        bridge.getWebView().addJavascriptInterface(ar, "DhivaARNative");
        bridge.getWebView().reload();   // a JS interface only appears on the next page load
        bridge.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // Keep YouTube, Spotify, maps etc. inside their iframes instead of opening Chrome.
                String scheme = request.getUrl().getScheme();
                if (!request.isForMainFrame() && ("https".equals(scheme) || "http".equals(scheme))) {
                    return false;
                }
                return super.shouldOverrideUrlLoading(view, request);
            }
        });
    }
}
