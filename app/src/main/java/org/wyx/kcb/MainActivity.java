package org.wyx.kcb;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {

    private static final int REQ_CREATE = 1001;
    private static final int REQ_OPEN = 1002;
    private static final int REQ_NOTIF = 1003;
    private static final int REQ_OCR = 1004;

    private WebView web;
    private String pendingContent = null;
    private boolean pageReady = false;
    private String pendingImport = null;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setTextZoom(100);
        web.setBackgroundColor(0xFFF2F5FA);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                if (pendingImport != null) {
                    deliverImport(pendingImport);
                    pendingImport = null;
                }
            }
        });
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebChromeClient(new WebChromeClient());
        setContentView(web);

        Reminders.createChannel(this);
        web.loadUrl("file:///android_asset/index.html");

        Intent in = getIntent();
        if (in != null && in.getData() != null) {
            pendingImport = readUri(in.getData());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getData() != null) {
            String t = readUri(intent.getData());
            if (pageReady) deliverImport(t);
            else pendingImport = t;
        }
    }

    private void deliverImport(String text) {
        if (text == null) return;
        web.evaluateJavascript("window.__onFileContent(" + org.json.JSONObject.quote(text) + ")", null);
    }

    private String readUri(Uri uri) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            return bos.toString("UTF-8");
        } catch (Exception e) {
            toastMsg("读取文件失败");
            return null;
        }
    }

    private void writeUri(Uri uri, String content) {
        try {
            OutputStream os = getContentResolver().openOutputStream(uri, "wt");
            if (os == null) throw new Exception("no stream");
            os.write(content.getBytes("UTF-8"));
            os.flush();
            os.close();
            web.evaluateJavascript("window.__onSaved(true,'已导出到所选位置')", null);
        } catch (Exception e) {
            web.evaluateJavascript("window.__onSaved(false,'导出失败，换个目录再试')", null);
        }
    }

    private void toastMsg(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_CREATE) {
            writeUri(uri, pendingContent == null ? "" : pendingContent);
            pendingContent = null;
        } else if (req == REQ_OPEN) {
            String t = readUri(uri);
            if (t != null) deliverImport(t);
        } else if (req == REQ_OCR) {
            runOcr(uri);
        }
    }

    private void runOcr(final Uri uri) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    String json = Ocr.recognize(MainActivity.this, uri);
                    final String js = "window.__onOcrResult&&window.__onOcrResult(" + org.json.JSONObject.quote(json) + ")";
                    runOnUiThread(new Runnable() {
                        public void run() { web.evaluateJavascript(js, null); }
                    });
                } catch (final Throwable e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    runOnUiThread(new Runnable() {
                        public void run() {
                            web.evaluateJavascript("window.__onOcrError&&window.__onOcrError(" + org.json.JSONObject.quote(msg) + ")", null);
                        }
                    });
                }
            }
        }).start();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_NOTIF) {
            boolean ok = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
            toastMsg(ok ? "提醒已授权" : "未授权，提醒不会响，课表照常使用");
        }
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("(function(){return window.__back?window.__back():false})()", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (!"true".equals(value)) {
                    finish();
                }
            }
        });
    }

    public class Bridge {
        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                public void run() { toastMsg(msg); }
            });
        }

        @JavascriptInterface
        public void saveFile(final String name, final String content) {
            pendingContent = content;
            runOnUiThread(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/octet-stream");
                    i.putExtra(Intent.EXTRA_TITLE, name);
                    try {
                        startActivityForResult(i, REQ_CREATE);
                    } catch (Exception e) {
                        toastMsg("没有可用的文件选择器");
                    }
                }
            });
        }

        @JavascriptInterface
        public void openFile() {
            runOnUiThread(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        startActivityForResult(i, REQ_OPEN);
                    } catch (Exception e) {
                        toastMsg("没有可用的文件选择器");
                    }
                }
            });
        }

        @JavascriptInterface
        public void pickImageForOcr() {
            runOnUiThread(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/*");
                    try {
                        startActivityForResult(i, REQ_OCR);
                    } catch (Exception e) {
                        toastMsg("没有可用的图片选择器");
                    }
                }
            });
        }

        @JavascriptInterface
        public void setReminders(final String json) {
            Reminders.schedule(MainActivity.this, json);
        }

        @JavascriptInterface
        public void requestNotifPermission() {
            if (Build.VERSION.SDK_INT >= 33) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
                        }
                    }
                });
            }
        }

        @JavascriptInterface
        public String platform() {
            return "android-" + Build.VERSION.SDK_INT;
        }
    }
}
